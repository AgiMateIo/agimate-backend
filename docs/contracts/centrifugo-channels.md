# Каналы Centrifugo

Real-time delivery to connected apps and agents. Channels are namespaced (`app`, `agent`, `user` —
see `ops/centrifugo/config.yaml`); all of them are server-side only, clients may
neither subscribe nor publish on their own.

Client connection and subscription tokens are ES256 JWTs signed by control-api with
`CENTRIFUGO_PRIVATEKEY`; Centrifugo verifies them with the matching public key in
`client.token.ecdsa_public_key`. This pair is independent of the user-JWT one.


## Неймспейсы

Конфигурация — шаблон `ops/templates/centrifugo.config.yaml`, из него
`ops/dev-init.sh` рендерит `ops/centrifugo/config.yaml`.

| Неймспейс | Назначение | История |
|---|---|---|
| `app` | Push тул-вызовов в подключённые приложения | 100 публикаций, 24 ч |
| `agent` | Доставка результатов и событий агентам | 100 публикаций, 10 мин |
| `user` | Все уведомления приложений, сообщения веб-чата тоже (`allow_tags_filter`, восстановление при реконнекте) | 1000 публикаций, 6 ч |

Во всех неймспейсах `allow_subscribe_for_client` и `allow_publish_for_client` — `false`:
подписки и публикации только серверные, клиент сам ни на что подписаться не может.

## Как публикуется

Всё, что уходит в Centrifugo, идёт через пакет `realtime` control-api
([decisions/realtime-notifications.md](../decisions/realtime-notifications.md)): домен сообщает факт
(`RealtimeEvent`), `RealtimeMessages` решает, в какой канал, с каким типом, тегами и нагрузкой он
уходит, `RealtimePublisher` отправляет. Правила одни для всех каналов:

- **только после коммита** транзакции, в которой случилось изменение; откаченное не уходит никогда;
- **сбой публикации ни на что не влияет** — он в логе, и только; потерянное событие чинит следующее
  чтение клиента, потерянную команду `agent:`/`app:` — таймаут вызова или рана;
- **одинаковые события одной транзакции** уходят один раз;
- **имя канала** собирает только `RealtimeChannels` — и для публикации, и для токена подписки.

## Что приходит в `user:{userId}`

Личный канал пользователя: события, которые надо получить, не находясь ни в одной конкретной
сущности. Токены — `POST /manage/centrifugo/token`, подписка одна на всё приложение. У неймспейса
включён `allow_tags_filter`, и каждое событие несёт теги — клиент может отфильтровать доставку на
стороне Centrifugo, а не разбирать всё подряд.

| Тип | Когда | Теги | Полезная нагрузка |
|---|---|---|---|
| `board.task.*` | изменения задач доски | `entity=board.task`, `boardId` | задача |
| `agent.request.*` | поручения между агентами команды: `started`, `appended`, `reported`, `cancelled` | `entity=agent.request`, `teamId` | строка поручения, как в `GET /manage/agentic-teams/{teamId}/requests/` |
| `session.created` | появилась сессия: новый веб-чат, первое событие коннекции, субагент | `entity=session`, `agentId` | строка, как в `GET /manage/sessions/` |
| `session.updated` | изменилась строка сессии: заголовок, закрытие, прочтение, сообщение веб-чата, начало и конец рана | `entity=session`, `agentId` | строка, как в `GET /manage/sessions/` |
| `webchat.agent.updated` | то же, если сессия веб-чата | `entity=webchat.agent`, `agentId` | строка `GET /manage/webchat/agents/` с `lastSession` плюс устаревшие плоские `lastMessage`/`lastSessionId` для старых клиентов |
| `webchat.message` | сообщение переписки веб-чата: ответ агента, `progress`, эхо своего | `entity=webchat.message`, `agentId`, `sessionId` | сообщение, как в [connectors/webchat.md](../connectors/webchat.md) |
| `session.tool_call` | результаты вызовов тулов пришли: inline-вью этих вызовов перечитывает данные | `entity=session.tool_call`, `agentId`, `sessionId` | `{sessionId, toolCallIds, toolCalls}` — дескрипторы `{toolCallId, name, connectionId, viewUri}` для вызовов, найденных в журнале; `viewUri = null` — вью нет, `toolCalls = null` — не резолвили, данные за `GET /manage/sessions/{id}/tool-calls/{toolCallId}` |

События сессий несут строку целиком, собранную после коммита: клиент заменяет строку по `id`
(контакт — по `agentId`), что бы ни поменялось, а повтор доставки ничего не портит. Когда какое из
них публикуется — [decisions/session-events.md](../decisions/session-events.md).

`webchat.message` едет в тот же `user:{userId}`: одна подписка на всё приложение вместо
переподписки при каждом открытии чата. Клиент раскладывает события по тегу `sessionId` у себя и
дедуплицирует по `messageId`.
