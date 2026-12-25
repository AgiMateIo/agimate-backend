# Webchat-коннектор

Чат пользователя с агентом из собственного фронта (аналог Telegram-канала, но платформа — наш UI).
Internal-коннектор без тулов и джоб: входящие приходят REST'ом (`/manage/webchat/**`, см.
OpenAPI, `/control/manage/webchat`), исходящие доставляются на фронт через Centrifugo.

Под `/manage/webchat` живёт **только транспорт** — старт чата, отправка в него, токен на его
живой канал, список контактов. Сама переписка (листинг, переименование, закрытие, история,
отметка прочитанного) — общий ресурс `/manage/sessions`, один на все каналы: сессия Telegram и
сессия вебчата отличаются транспортом, а не тем, чем является переписка.

## Модель

- **Одна connection на пользователя** — контекстный коннектор со scope `USER`
  (`scope_id = userId`). Материализуется `ConnectionBindingService` find-or-create при первом чате
  с любым агентом; агенты подключаются к ней binding'ами `agent_connections`. Отвязка последнего
  агента сворачивает connection.
- **Канал per-agent** — `(agentId, "webchat", connectionId)`, handler `webchat`, создаётся лениво
  при первой сессии с агентом (`ChannelService.create` — с валидацией и binding'ом источника).
- **Сессии = `agent_sessions`** (тот же single-writer/steering/history-контур, что и у Telegram),
  но выбираются **явно**: фронт создаёт новую сессию в любой момент (`createNew`, минуя
  12h-TTL-эвристику), а `sessionId` едет в триггере declared prompt-`ChannelInfo` —
  `ChannelRouteResolver` использует объявленную открытую сессию вместо `findOrCreateActive`.
- **Audience обязателен**: connection общая, поэтому входящий триггер несёт
  `TriggerAudience.targetAgentIds = [агент канала]` — иначе fanout на всех привязанных агентов.

## Доставка вывода агента

`WebchatChannelHandler` — единственный handler с `deliverProgress = true`: роутер заполняет
progress-роль `Channels` тем же каналом, и worker шлёт и промежуточные строки, и финальный ответ
(`SendChannelMessage.stream = progress|answer|error`; поле добавлено в proto, пустое = answer).

`handleOutput` не вызывает тулов: `WebchatMessagePublisher` пишет строку в `webchat_messages`
(идемпотентно по `(session_id, message_id)` — worker шлёт детерминированные id, DBOS-replay не
дублирует) и после коммита публикует событие в личный канал пользователя `user:{userId}` — тип
`webchat.message`, теги `entity=webchat.message`, `agentId`, `sessionId`:

```json
{ "type": "webchat.message",
  "payload": { "sessionId": "...", "channelId": "...", "agentId": "...", "messageId": "...",
               "direction": "AGENT", "stream": "answer", "text": "...",
               "parts": [ { "type": "image", "fileId": "agf_…", "mime": "image/png",
                            "size": 384211, "url": "/files/agf_…?exp=…&sig=…" } ],
               "error": null,
               "createdAt": "..." } }
```

Поле `error` — nullable машинный дескриптор ошибки `{code, params}` у сообщения с
`stream = "error"`; у остальных и у старых строк — `null`. Как оформить ошибку, решает фронт,
`text` остаётся запасным отображением ([decisions/message-error-codes.md](../decisions/message-error-codes.md)).

События — at-least-once (replay переиздаёт), фронт дедуплицирует по `messageId`. Echo сообщений
пользователя публикуется тем же типом с `direction=USER` (синхронизация вкладок). Неймспейс `user`
включает history+recovery — реконнект добирает пропущенное. Сбой публикации ни на что не влияет:
строка уже в истории, и клиент увидит сообщение, перечитав её.

## Непрочитанное и бейджи

Указатель прочтения — `agent_sessions.last_read_message_id`: строка `webchat_messages`, до которой
пользователь дочитал. Именно `id` строки, а не `message_id` доставки: `id` — uuidv7, и его порядок в
PostgreSQL совпадает с временным, поэтому сравнение точное и без ничьих внутри миллисекунды.

Непрочитанным считается сообщение с `direction = AGENT` и `stream ≠ progress` — то есть `answer` и
`error`. Промежуточные строки в счётчик не идут: один ответ проходит через десяток `progress`, и
бейдж сказал бы «12» про одну реплику. `error` идёт: провалившийся запуск по расписанию иначе
останется незамеченным.

Указатель двигают три события, и всегда только вперёд (`advanceReadPointer`) — иначе второе
устройство, открывшее старый вид переписки, отменило бы прочтение первого:

- явная отметка `POST /manage/sessions/{id}/read` (тело `{lastReadMessageId}`; без тела —
  до конца сессии);
- отправка своего сообщения — написал, значит прочитал;
- закрытие сессии: закрытая переписка хранит историю, но больше не просит внимания в списках.

**Бейдж, когда открыт список, а не чат.** Сообщение, не `progress`, двигает строку сессии и строку
контакта — события `session.updated` и `webchat.agent.updated` в том же `user:{userId}` со строкой
целиком ([decisions/session-events.md](../decisions/session-events.md)). Потерянный бейдж чинится
следующим листингом.

## Списки: что несёт строка

`GET /manage/sessions/` отдаёт, кроме самой строки, три вычисляемых поля: `unreadCount`,
`lastMessage` (превью, обрезанное до 160 символов; `progress` не превью) и `isRunning`. Все три
считаются по `webchat_messages`, поэтому у сессии другого коннектора приходят нулями:
непрочитанное внешнего мессенджера ведёт он сам, а не мы.

Строка `GET /manage/webchat/agents/` вместо `lastMessage` несёт `lastSession`: `sessionId`,
`title` и `lastMessage` сессии, из которой пришло последнее видимое сообщение агента (её же
открывает тап); `lastSession = null`, пока сообщений нет. `lastActivityAt` — отдельная величина,
`MAX(agent_sessions.last_activity_at)`: ответ агента её не двигает, и у новой пустой сессии она
есть при `lastSession = null`.

`GET /manage/webchat/contacts/` оставлен для старых клиентов и помечен deprecated: он проксирует
список агентов и перезаполняет прежние плоские поля `lastMessage` и `lastSessionId` из
`lastSession`. Живое событие `webchat.agent.updated` несёт строку с обоими наборами полей, чтобы её
поняли и старые, и новые клиенты.

`isRunning` — есть ли у сессии живой ран: `RUNNING`, либо `ENQUEUED` не старше порога сметателя
(15 минут). Порог обязателен: `ENQUEUED` не подметается ничем, и ран, который воркер так и не взял,
иначе оставил бы «печатает…» гореть вечно.

Список агентов вебчата — отдельный эндпойнт, а не поля в `GET /manage/agents/`: список отсортирован
по свежести переписки, ключ сортировки — агрегат по `agent_sessions`, и склеить такой порядок на
клиенте из двух листингов между страницами нельзя. Каждое из трёх полей — один батч-запрос на
страницу, а не запрос на строку.

## Два хранилища, одно на канал

| Таблица | Что хранит | Кто пишет |
|---|---|---|
| `webchat_messages` | собственный лог вебчата: что реально показано пользователю (USER + AGENT answer/progress), вложения в `parts` и идентификаторы вызовов тулов в `tool_call_ids` | control-api на границе доставки |
| `channel_session_messages` | общая проекция доставленного для каналов без своего лога (Telegram, ACP) | control-api из `SaveMessage` |

`tool_call_ids` — единственное, что строка `TOOL_CALL` знает о вызовах: сами аргументы и результаты
остаются в `tool_call_logs`. История (`GET /manage/sessions/{id}/messages/`) отдаёт рядом `toolCalls`
— дескрипторы `{toolCallId, name, connectionId, viewUri}` для вызовов, найденных в журнале;
`viewUri = null` — вью нет, `null` вместо массива — не резолвили. Страницу вью и данные вызова
по-прежнему отдают `GET /manage/agents/{agentId}/views/content` и
`GET /manage/sessions/{id}/tool-calls/{toolCallId}` ([connector-views.md](../decisions/connector-views.md)).

Вебчат объявляет капабилити `ChannelMessageLog` (`WebchatChannelHandler`), поэтому платформа для него
`channel_session_messages` не пишет. `GET /manage/sessions/{id}/messages/` спрашивает капабилити
сессии, а без неё читает общую проекцию и приводит обе к одной форме. Раздвоение хранилища клиенту
не видно намеренно. См. [../decisions/message-stores.md](../decisions/message-stores.md).

## Файлы

**Вложения ответа агента работают** (attach-конвенция, `docs/connectors/files.md`):
`supportsOutboundAttachments = true`, `OutboundMessage.parts` пишутся в `webchat_messages.parts`
(без URL — только `type/fileId/mime/size` плюс `name`, если у файла оно есть) и уходят фронту в событии и истории со свежим
подписанным URL содержимого (`GET /files/{fileId}?exp&sig`, TTL `app.files.url-ttl`). Parts несёт
только answer-стрим. Изображения фронт рендерит `<img src>` прямо по ссылке.

**Входящие файлы от пользователя работают** (docs/connectors/files.md, раздел «Входящие вложения»):
`POST /manage/files` (multipart) → `id`, затем `parts: [{fileId}]` в send-запросе — своего
эндпойнта загрузки у вебчата нет, файловый слой общий.
`WebchatService` валидирует владение/READY/TTL, кладёт `parts` в data триггера; `handleInput` мапит
их в `InboundMessage.parts` + текст-стаб. Воркер тянет байты изображения `GetFile`'ом при LLM-вызове
и подаёт модели как `Media` («зрение»). Эхо USER-сообщения несёт свои `parts` (подписанный URL).
