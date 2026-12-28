---
status: implemented
created: 2026-12-28
updated: 2026-12-28
---

# Назначение агента в команду и исключение из неё

Команда агента (`agents.agentic_team_id`) раньше задавалась только при создании
(`CreateAgentRequest.agenticTeamId`): перевести существующего агента в команду или вывести из неё
через API было нельзя. Теперь это делают HTTP API и platform-коннектор, а командные навыки
следуют за членством.

## Решения

- **Командные подресурсы HTTP** (`ManageAgenticTeamController`):
  - `PUT /manage/agentic-teams/{teamId}/agents/{agentId}` — назначить или перевести; возвращает
    `AgentResponse`; при уже текущей команде членство не меняется, но недостающие командные
    навыки доводятся (лечит старых агентов).
  - `DELETE /manage/agentic-teams/{teamId}/agents/{agentId}` — исключить; no-op, если агент не в
    этой команде (идемпотентно, чужую команду не трогает).
  - Владение агентом и командой проверяется (404/403 на чужие, как в `AgentService.create`).
  - Схема БД не менялась: `agents.agentic_team_id` и FK уже были. Путь
    `/manage/agentic-teams/**` уже в JWT-цепочке, `SecurityConfig` не тронут.
- **Командные навыки синхронны с членством**: набор `TEAM_SKILL_NAMES = {agents, board}`
  (`AgentService`). При вступлении в команду (и при создании в команде) привязываются
  недостающие системные навыки по языку агента; при выходе системные навыки с этими именами
  снимаются. Пользовательский навык с тем же именем не трогается; при уже занятом имени
  системный навык пропускается (без 409). Незасеянный навык пропускается с предупреждением.
- **Platform-коннектор**: в `update_agent` добавлен `teamId` — не передан = не трогать,
  `isBlank()` = выйти из команды, UUID = назначить/перевести. Владение командой проверяется до
  вызова сервиса и чужая/несуществующая команда читается как «Team not found» (та же проверка
  добавлена в `create_agent(teamId)`). Изменение команды идёт в той же транзакции, что и поля,
  через перегрузку `AgentService.patch(id, userId, command, TeamChange)`; общий
  `AgentUpdateCommand` не расширялся.
- **Доска** (`BoardService`): задачи при исключении остаются на агенте (автоснятия
  `assignee_agent_id` нет), но адресаты board-триггеров фильтруются по текущему членству в
  команде (`resolveTaskParticipantIds`), поэтому исключённый агент не получает события доски даже
  с оставшейся привязкой коннектора; переназначение задачи с исполнителя, вышедшего из команды
  (или удалённого), разрешено.
- **История поручений `ask_agent`** не переносится: запросы команды фильтруются по текущему
  `agents.agentic_team_id` адресата; входящие ветки переведённого агента переезжают в новую
  команду, при выходе из команды пропадают из командных представлений.
- **Realtime-событий** не добавлено; клиент перечитывает агента/состав команды обычными GET-ами.
- Сид-текст `seed/skills/*/platform/SKILL.md` и `seed/skills/*/board/SKILL.md` подчиняется
  seed-only-if-missing: на засеянных окружениях старый текст навыка (включая прежнее claim-правило
  доски) остаётся до обновления сида. Описание параметра `edit_task` в коде действует сразу.

## План

- [x] `AgentService`: `assignToTeam`, `removeFromTeam`, синхронизация командных навыков
  `agents` + `board`, `create` через общий помощник, `TeamChange` и перегрузка `patch`.
- [x] HTTP: `PUT/DELETE /manage/agentic-teams/{teamId}/agents/{agentId}`.
- [x] Platform-коннектор: `update_agent(teamId)`, проверка владения командой в `update_agent` и
  `create_agent`.
- [x] Доска: фильтр адресатов по членству, переназначение с не-члена.
- [x] Тесты: `AgentServiceTest`, `ManageAgenticTeamControllerTest`,
  `PlatformAgentToolServiceTest`, `BoardServiceTriggerTest`.
- [x] Документация: `docs/connectors/platform.md`, `docs/connectors/agents.md`,
  `docs/decisions/platform-admin-mcp.md`, `docs/decisions/agent-to-agent-internal.md`, `docs/README.md`.
