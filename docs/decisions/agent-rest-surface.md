---
status: implemented
created: 2026-12-25
implemented: 2026-12-25
---

# REST-поверхность внешнего агента: привязка, пригодность, ABAC

Внешний мозг (n8n, самописный агент) ходит под ключом агента (`agnt…`) и должен видеть и уметь
ровно то же, что видит воркер или MCP-клиент того же агента. Три гейта идут строго по порядку:

1. **Явная привязка** — активная строка `agent_connections`. Нет привязки — подключения для агента
   не существует, даже если оно принадлежит тому же пользователю. Это проверяет и ABAC
   (`ConnectionAccessEvaluator`), и каждый листинг.
2. **Пригодность** — `Connection.isUsable()`: включено и авторизовано. Выключенное или с
   протухшим OAuth подключение не показывается и не вызывается.
3. **ABAC** — `PolicyKind.TOOL` / `PolicyKind.TRIGGER` на привязке: default-allow, DENY и
   `params_filter` сужают выданное.

Эталон реализации — `McpToolCatalog`; REST-поверхность повторяет его семантику, а не заводит свою.

## Эндпойнты

| Эндпойнт | Что отдаёт | Гейты |
|---|---|---|
| `GET /agent/connections/` | Привязанные пригодные подключения (`AgentConnectionsService`) | привязка + usable |
| `GET /agent/tools/` | Тулы по подключениям: `connectionId`, `connectorCode`, `fullCode`, `name`, `displayName`, `description`, `params`, `inputSchema` (`AgentToolCatalogService.availableTools`) | привязка + usable + видимость требования + ABAC |
| `GET /agent/tools/{connectorCode}` | Тулы коннектора для агента; с `connectionId` — ровно его, без — единственное привязанное usable-подключение (STATIC); несколько — 400, ноль — 404 | привязка + usable + совпадение кода + видимость + ABAC |
| `POST /agent/tool/call` | Вызов тула (`AgentToolCallService.processAgentToolCall`) | `connectionId` обязателен; привязка + usable; `connectorCode` выводится из подключения, несовпадение присланного — 400; имя должно входить в тулы подключения; ABAC |
| `GET /agent/tool/result/{id}` | Результат своего вызова | `(externalId, agentId)` |
| `GET /agent/triggers/` | Триггеры по подключениям (`AgentService.getAvailableTriggers`) | привязка + usable + ABAC TRIGGER |
| `GET /agent/settings` | `tools` — тот же каталог, что `/agent/tools/`; `triggers` — плоские имена | как выше |

Ошибки: `connectionId` пуст или не UUID — 400; чужое или не привязанное подключение — 404
(существование не раскрывается); привязанное, но непригодное — 403; несовпадение `connectorCode` —
400; тул не из набора подключения — 404.

Идемпотентность `/agent/tool/call` прежняя: существующий `(agentId, id)` с тем же `name`+`input` —
replay и тот же id, иное содержимое — 409. Replay не проходит через валидацию подключения: смена
политики не превращает уже принятый вызов в ошибку.

## Почему `connectorCode` выводится из подключения

ABAC и привязка оцениваются по `connectionId`, а исполнение выбирало коннектор по
`connectorCode` из запроса. Внешний агент мог привязать любую свою привязку и подставить код
чужого коннектора — ABAC проходил, а исполнялся тул коннектора, не выданного агенту (включая
`platform`). Теперь код всегда берётся из `connections.connector_code`, присланный несовпадающий
отклоняется 400.

## Отклонённые варианты

- Объединять тулы нескольких подключений одного кода без `connectionId` — теряет привязку к
  конкретному подключению, а без неё ABAC неприменим; «первое попавшееся» недетерминировано.
- Игнорировать присланный `connectorCode` молча — ошибка клиента должна быть видна.
- Валидировать запросы в `AgentToolCallService.processToolCall` для всех путей — сломало бы
  внутренние вызовы (gRPC воркера, каналы, MCP), которые собирают запрос из доверенных данных и
  идут мимо HTTP-границы.

## Отложено

- Rate limit на `/agent/tool/call` и `/agent/tool/result/{id}`.
- Ограничение `/agent/tool/check` и `/agent/tool/result` LOOPBACK-коннектором.
- Ограничение `/agent/centrifugo/token` типом `CENTRIFUGO`.
- Выравнивание `/agent/skills/` с MCP (тело `SKILL.md`), `/agent/context`, `/agent/llm/`.
