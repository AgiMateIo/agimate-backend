---
status: implemented
created: 2026-12-25
implemented: 2026-12-25
---

# REST-поверхность внешнего агента: привязка, пригодность, ABAC

Внешний мозг (n8n, самописный агент) ходит под ключом агента (`agnt…`) и должен видеть и уметь
ровно то же, что видит воркер или MCP-клиент того же агента. Инвариант один на всю платформу:
**вызов тула допускается, только если подключение принадлежит пользователю агента, активно
привязано к нему (`agent_connections`), пригодно (`Connection.isUsable()`: включено и
AUTHORIZED), а код коннектора, имя тула и правила ABAC берутся из этого подключения, а не из
запроса.**

Инварианты разложены по одному месту ответственности:

| Слой | Где | Что гарантирует |
|---|---|---|
| Owner-scoped выборки | `ConnectionRepository.findBoundToAgent`, `findActiveBoundConnection`, `findActiveBoundToAgent`, `findActiveBoundConnectorCodes` | привязка + владелец (`connections.user_id = agents.user_id`) + неудалённость — в JPQL, не в сервисах |
| Лестница доступа | `AgentConnectionAccess` | привязка/владелец/удалённость → 404 (существование не раскрывается) → несовпадение `connectorCode` → 400 (нейтральный, без настоящего кода) → пригодность → 403 |
| Гейт исполнения | `ToolCallGate` | режим `EXECUTE`/`LOOPBACK_CHECK` (LOOPBACK-коннекторы — отдельный протокол), членство тула по аудитории (`MODEL`/`VIEW`/`ALL`), `requiresConnector`, ABAC (`evaluate`/`evaluateAll`), `params_filter`; `evaluateStored` для replay (сверяет `log.userId == agent.userId`), `requireLoopbackResult` для `/tool/result` |
| Журнал | `ToolCallLogService.createLog(Agent, Connection, …)` | `connector_code` и `connection_id` берутся из переданного `Connection`; `run_id`/`agent_session_id` проверяются на принадлежность агенту |
| Доставка | `ConnectorService.pushToConnector` | последний рубеж: `connection_id` строки — подключение владельца, `connector_code` совпадает с подключением |

`isUsable` живёт в лестнице и листингах, **не** в `ConnectionAccessEvaluator`: у него кэш
решений на 5 минут, не инвалидируемый по `enabled`/`authStatus`. ABAC — только политики.

## Эндпойнты

| Эндпойнт | Что отдаёт | Гейты |
|---|---|---|
| `GET /agent/connections/` | Привязанные пригодные подключения (`AgentConnectionsService` → `AgentConnectionAccess.listUsable`) | привязка + владелец + usable |
| `GET /agent/tools/` | Тулы по подключениям: `connectionId`, `connectorCode`, `fullCode`, `name`, `llmName`, `description`, `params`, `inputSchema` (`AgentToolCatalogService`) | привязка + владелец + usable + `ToolAvailability` + ABAC |
| `GET /agent/tools/{connectorCode}` | Тулы коннектора для агента; с `connectionId` — через `AgentConnectionAccess.requireAccessible`, без — единственное пригодное привязанное подключение (STATIC; несколько — 400, ноль — 404) | лестница + видимость + ABAC |
| `POST /agent/tool/call` | Вызов тула (`AgentToolCallService` → `ToolCallGate`, аудитория `MODEL`) | `connectionId` обязателен; лестница; членство (тул ∈ MODEL-набору подключения); `requiresConnector`; ABAC + `params_filter` |
| `GET /agent/tool/result/{id}` | Результат своего вызова | `(externalId, agentId)` |
| `POST /agent/tool/check`, `POST /agent/tool/result` | Протокол LOOPBACK-коннекторов (`claude-code`) | только `ExecutionKind.LOOPBACK`; иной коннектор — 400; результат — только для LOOPBACK-лога привязанного пригодного подключения; replay `/check` пересчитывает решение, а не отдаёт сохранённый эффект |
| `GET /agent/triggers/` | Триггеры по подключениям (`AgentService.getAvailableTriggers`) | привязка + владелец + usable + ABAC TRIGGER |
| `GET /agent/settings` | `tools` — тот же каталог, что `/agent/tools/`; `triggers` — плоские имена | как выше |

Ошибки: пустой или невалидный `connectionId` → 400; чужое, удалённое или непривязанное подключение
(в т.ч. с несовпадающим `connectorCode`) → 404; несовпадение кода у привязанного подключения → 400;
привязанное, но непригодное → 403; тул не из набора подключения для аудитории → 404. Для STATIC без
`connectionId` привязанное непригодное даёт 404 (существование не раскрывается).

## Идемпотентность и replay

Существующий `(agentId, id)`: тот же `name`+`input`+`connectionId` — replay, иной — 409. Завершённый (или DENY)
вызов на replay отдаёт id/эффект без исполнения. Незавершённый ALLOW перепроверяется
`ToolCallGate.evaluateStored` по **сохранённой строке** (не по запросу: подключение привязано и
пригодно, `log.connectorCode` — код подключения, `log.userId` — пользователь агента, тул в
каталоге, ABAC) и только потом доставляется. Строка, созданная до гейта с подменённым кодом
коннектора (или после снятия привязки/выключения подключения), не исполняется.

## Контекст вызова: `runId` и `agentSessionId`

Единственный писатель — `ToolCallLogService.createLog`: ран (`agent_runs`) и сессия
(`agent_sessions`) обязаны принадлежать агенту. Если дан `runId`, сессия выводится из
`agent_runs.session_id`; присланная другая — 400. Валидный, но неизвестный или чужой id — 404
(неотличимо от «не существует»). Битый/не-UUID — тихо игнорируется как отсутствующий. Миграция
`2026/12/25-01-tool-call-log-foreign-context.xml` обнуляет чужие ссылки в старых строках.
Потребители (`RunEvents.toolFinished`, флаг отмены, usage, `ConnectorEnv`) читают уже проверенную
строку.

## Имена тулов

`ToolNames.llmName(namespace, connectorCode, name, taken)` в общей библиотеке — одно правило для
воркера (`RunCatalog`, `ToolRegistry`), MCP (`McpToolCatalog`) и REST: `{namespace}__{name}`, каждый
компонент санитизирован в `[A-Za-z0-9_-]`, длина ≤ 64 с hash-хвостом, коллизия получает `_2`.
`namespace` — `ConnectionNamespaces.of`: internal → `connector_code`, external → `full_code`;
пустой namespace заменяется кодом коннектора. В REST-ответе `GET /agent/tools/` это поле `llmName`
(не подпись). Триггеры не LLM-функции: у них остаётся человекочитаемая подпись `displayName`
(`{namespace}.{name}`, `ToolNames.unique` для дедупликации).

## Отложено

- Rate limit на `/agent/tool/call` и `/agent/tool/result/{id}`.
- Ограничение `/agent/centrifugo/token` типом `CENTRIFUGO`.
- Выравнивание `/agent/skills/` с MCP (тело `SKILL.md`), `/agent/context`, `/agent/llm/`.
- Перепроверка привязки в момент асинхронного исполнения (TOCTOU между гейтом и `executeAndRecord`).
- Декларация тулов LOOPBACK-коннектора: membership для LOOPBACK пропускается, ABAC по умолчанию
  разрешает любое имя на привязанном `claude-code`.
