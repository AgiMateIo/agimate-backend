---
status: implemented
created: 2026-12-15
implemented: 2026-12-16
---

# Коды ошибок в сообщениях каналов: машинный дескриптор `{code, params}`

Когда у пользователя исчерпан лимит тарифного плана, бэкенд собирает готовый русский текст отказа
и доставляет его как обычное ERROR-сообщение — через воркер, в канал, откуда пришёл запрос. Кроме
строки текста в сообщении нет ничего: ни канал, ни фронт не знают, что именно случилось, и не
могут предложить действие — ссылку на экран тарифов или кнопку «продлить план / купить сброс».

Решение — необязательный машинный дескриптор ошибки у сообщения, который едет по существующему
пути доставки. Веб-чат отдаёт его фронту в событии и истории, фронт сам строит ссылку; Telegram сам
оформляет сообщение (текст плюс кнопка-ссылка); остальные каналы продолжают показывать текст.

## Форма

Один тип `MessageError(String code, Map<String, String> params)` на всех границах: домен, JSONB,
proto, payload события, HTTP-ответ. JSON везде один:

```json
{
  "code": "plan.quota_exceeded",
  "params": {
    "window": "FIVE_HOURS",
    "scope": "PLAN",
    "resetsAt": "2026-12-15T13:40:00Z"
  }
}
```

- `stream = "error"` отвечает на вопрос «это ошибка?» — как и раньше.
- `error.code` — стабильная строка вида `область.событие`, словарь открытый: незнакомый код
  потребитель игнорирует и показывает `text`.
- `error.params` — плоский словарь строк-идентификаторов и меток времени, документированный для
  каждого кода.
- `text` остаётся готовым для человека текстом и запасным отображением для всех, кто код не знает.
- `error` значим только для `MESSAGE_KIND_ERROR`; у остальных видов сообщений поле игнорируется.

Константы кодов control-api — в `MessageErrorCodes`; коды воркера — в `WorkerErrorCodes`
(`agent-worker`, пакет `agent.error`). Отдельного реестра схем параметров в коде не заводим:
контракт — таблица ниже и место потребления.

### Политика параметров

- Параметры появляются там, где потребитель по ним действует, или где они уточняют причину кода
  (идентификатор состояния, номер шага, HTTP-статус). Только идентификаторы и моменты времени
  (ISO-8601 UTC): никакого отображаемого текста, ссылок, секретов и пользовательского контента.
  Значения ASCII — они идут в gRPC-метаданные и лог-безопасные поля.
- Код и текст рождаются в одной точке (у квоты — `PlanQuotaEnforcer`, у воркера — ветка отказа),
  чтобы не разошлись: текст не разбирается обратно в структуру.
- Новый ключ добавляется аддитивно; у кода без уточнений `params` — пустая карта.

## Каталог кодов

Все места, где рождается пользовательское ERROR-уведомление прогона. Список исчерпывающий.

| Код | Кто формирует и когда | Фаза | Параметры |
| --- | --- | --- | --- |
| `plan.quota_exceeded` | control-api, `PlanQuotaEnforcer`: общий лимит окна или потолок разреза исчерпан | 1 | см. ниже |
| `agent.step_limit_exceeded` | воркер, `MaxTurnsExceeded` | 2 | `limit` — число шагов (`maxTurns`) |
| `llm.model_unavailable` | воркер, `LlmCall`: модель не настроена, недоступна или провайдер выключен (`NOT_FOUND`, `FAILED_PRECONDITION`) | 2 | `reason`: `not_configured` (нет привязки / модели) \| `unavailable` (провайдер выключен) |
| `llm.auth_failed` | воркер, `LlmCallError` с HTTP 401/403 | 2 | `httpStatus`: `401` \| `403` |
| `llm.call_failed` | воркер, `LlmCallError` прочее: HTTP 5xx/429/400, сеть, отказ выдачи credentials | 2 | `httpStatus` — есть только у HTTP-ошибки |
| `llm.empty_response` | воркер, `EmptyAnswerExhausted` | 2 | — |
| `llm.response_truncated` | воркер, `LlmResponseIncomplete` (`LENGTH` или `BROKEN`); у `BROKEN` свой текст об обрыве соединения | 2 | `reason`: `LENGTH` \| `BROKEN` |
| `llm.response_filtered` | воркер, `LlmResponseIncomplete` (`CONTENT_FILTER`) | 2 | — |
| `internal.error` | воркер, `reportInfraFailure` (исчерпаны ретраи шагов, control-api недоступен и т. п.) | 2 | — |

Ошибкой не является: отмена прогона (`RunCancelled`) уходит как `answer`; служебные ответы
платформы («нечего останавливать») — тоже `answer`; отказы и ошибки инструментов, включая
`ToolUsageGate`, уходят модели результатом инструмента, а не пользовательским ERROR-сообщением.

### `plan.quota_exceeded` (фаза 1)

| Ключ | Когда есть | Значение |
| --- | --- | --- |
| `window` | всегда | `FIVE_HOURS` или `WEEK` — исчерпанное окно (дальнее, если оба) |
| `scope` | всегда | `PLAN` — общий лимит окна; `CAP` — потолок разреза |
| `resetsAt` | всегда | момент сброса, ISO-8601 UTC (`2026-12-15T13:40:00Z`) |
| `resource` | `scope = CAP` | `LLM` или `TOOL` |
| `purpose` | потолок на назначение LLM | имя `LlmPurpose` (`CHAT`, `IMAGE`, …) |
| `connectorCode`, `toolName` | потолок на инструмент TOOL | как в `PlanQuotaEnforcer` |

Потолок на группу («на модели» / «на инструменты») — это `scope = CAP` и `resource` без
уточняющих ключей.

## Поток

```
PlanQuotaEnforcer
  └─ QuotaExceededException(message, window, MessageError)
       └─ gRPC RESOURCE_EXHAUSTED: description = text,
          trailers agimate-error-code / agimate-error-params (JSON)
            └─ воркер: ControlApiCallException.error = ErrorNotice(code, params)
                 └─ LlmCall.Reply.userError(text, error)
                      └─ LlmCallError → AgentRunAborted(userNotice, error)
                           └─ ChannelMessageLog.error(text, error)
                                └─ SaveMessage(kind = ERROR, text, error)
                                     └─ control-api: MessageLogService.save
                                          ├─ история: JSONB error в строке
                                          └─ доставка: OutboundMessage(text, parts, error)
                                               ├─ веб-чат: строка + событие + история
                                               └─ Telegram: текст + кнопка по коду
```

- Воркер дескриптор не интерпретирует — только переносит; единственный писатель событий диалога —
  `SaveMessage`. Всё, что видит пользователь, идёт через него.
- Хранение — nullable JSONB-колонка `error` в обеих таблицах истории (`webchat_messages` и
  `channel_session_messages`): `{"code": "...", "params": {...}}`; у старых строк и не-ошибочных
  сообщений `null`.
- Веб-чат отдаёт `error` в событии `webchat.message` и в истории (`SessionMessageResponse`); пуш
  `WebchatAgentMessageEvent` не меняется.
- Telegram строит из `error.code = plan.quota_exceeded` inline-кнопку-ссылку на экран тарифов
  через существующий `replyMarkup`; адрес — `app.frontend.base-url` + `/plans`
  (`TelegramChannelHandler.PLANS_PATH`), подпись — `ChannelTexts.PLANS_ACTION`
  (`channel.plans-action`, ru: «Тарифы и лимиты», fallback «Plans and limits»). Текст сообщения
  остаётся тем, что пришёл в `text`.

## Совместимость и выкатка

- Все поля новые и необязательные: proto3 игнорирует неизвестные номера, JSON — неизвестные ключи,
  старые строки дают `null`.
- Любой порядок выката control-api и воркера безопасен: старый воркер не читает trailers и присылает
  `error = null` — пользователь получает прежний текст; новый воркер со старым control-api просто не
  получает trailers.
- Drain не требуется: изменение `SaveMessage` аддитивно.
- Чекпоинт шага `llm_call` (`LlmCallDispatcher.Checkpoint`) получил одиннадцатый nullable-компонент
  `error`, но и для него drain не нужен: сериализатор DBOS (Jackson 3, default typing) читает старый
  JSON без `error` как `error = null`, а в обратную сторону игнорирует неизвестное поле — новый
  чекпоинт, прочитанный прежним воркером, лишится только `error`, остальные поля не пострадают.
  Совместимость в обе стороны держится на том, что сериализатор игнорирует неизвестные поля; если
  это поведение когда-нибудь изменится, добавление компонента чекпоинта снова потребует drain.
- Идемпотентность и повторы не меняются: дескриптор едет в том же сообщении с тем же `messageId`.

## Фазы

- **Фаза 1 (сделана).** Механизм целиком и его наполнение для `plan.quota_exceeded` с параметрами.
- **Фаза 2 (сделана).** Воркер заполняет коды своих уведомлений (строки «2» в каталоге) и
  параметры к ним — все пользовательские ERROR-уведомления прогона несут дескриптор. Механизм
  фазы 1 не менялся; каналы и фронт на новые коды реагируют по общему правилу: незнакомый код —
  показывают `text`.

## План

- [x] control-api: `MessageError`, `MessageErrorCodes`, `error` в `QuotaExceededException` и
      заполнение `plan.quota_exceeded` в `PlanQuotaEnforcer`
- [x] control-api: trailers `agimate-error-code` / `agimate-error-params` у `RESOURCE_EXHAUSTED`;
      воркер читает их в `ControlApiCallException.error`
- [x] воркер: перенос `ErrorNotice` через `Reply` → `LlmCallError` → `AgentRunAborted` →
      `ChannelMessageLog` в `SaveMessageRequest.error`
- [x] control-api: JSONB-колонка `error` в `webchat_messages` и `channel_session_messages`;
      `OutboundMessage.error` и его доставка без потерь
- [x] веб-чат: поле `error` в событии `webchat.message` и истории `SessionMessageResponse`
- [x] Telegram: кнопка-ссылка для `plan.quota_exceeded`
- [x] документация: `worker-protocol.md`, `channels-and-triggers.md`, `realtime-notifications.md`,
      `message-stores.md`
- [x] фаза 2: коды и параметры уведомлений воркера
