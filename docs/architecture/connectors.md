# Архитектура коннекторов (control-api)

Единый SPI для internal- и integration-коннекторов. Пакет: `ru.agimate.controlapi.connectors`.

## Реестр экземпляров (`connections`)

Подключённый экземпляр любого коннектора — строка `connections` (`id` = `connection_id` во всём
downstream: channels, ABAC-политики, trigger/tool-логи, `connector_jobs`). Сворачивает прежний
`integration_credentials`; на `apps` ссылается через `app_id` (app-авторизация и привязка устройства
не дублируются).

- `connector_code` (тип, FK→`connectors`) + `sub_code` (дискриминатор экземпляра: telegram-username,
  MCP-host, app-имя) → `full_code = connector_code + "_" + sub_code` (`mcp_context7`) — стабильный
  клиентский handle и префикс неймспейса тулов. Сборка — `connectors/core/FullCodes`.
- Уникальность среди активных строк: `(connector_code, user_id, sub_code)` и `(full_code, user_id)`
  (partial unique `WHERE deleted_at IS NULL`).
- `id` назначается явно при создании (`UUIDUtils.generateUUIDv8()` для интеграций, `app.id` для APP,
  старый id при бэкфилле) — поэтому не генерится БД.

**Секреты** (`secrets`) — envelope-шифрование (`connectors/core/secret`). На каждый секрет случайный
DEK шифрует данные (AES-256-GCM); DEK шифруется KEK (один источник, `app.secrets.encryption-key`) с
AAD = `entity + owner_id` (нельзя расшифровать, перенеся строку на другого владельца). Outbound-креды
коннектора лежат в `secrets`, адресуются `connections.secret_id`; inbound-verifier приложения
(`apps.key_*`) — невозвратный, в `secrets` не кладётся.

**Открытая часть учётных данных** (`connections.params`, JSONB) — поля формы, которые коннектор не
объявил `SECRET` (`CredentialField.Type`); у MCP это `url`, у Telegram — ничего. В секрете остаются
поля `SECRET`, вычисленное проверкой (`derivedCredentials`) и OAuth-состояние. Коннектор видит одну
склеенную карту; читает и пишет обе части только `ConnectionCredentialStore`, раскладывая по
объявлению. URL с userinfo или query остаётся в секрете, хотя поле открытое: в query кладут ключи.
Значения нормализуются по типу поля до проверки (`URL`/`TEXT` — `trim`), тем же правилом, что
`params` навыка. Открытая часть отдаётся в `ConnectionResponse.params` и по ней навык находит
экземпляр (ниже). Решение — [../decisions/skills-for-connection.md](../decisions/skills-for-connection.md).

**Traits** — type-level дескриптор на `connectors`: **только функциональные оси** — те, на которых
ветвится механика; у каждой ровно один механизм-читатель. Источник истины — SPI
`ConnectorHandler.traits()` (агрегат `ConnectorTraits`), заполняется бутстрапом
(`Connector.applyTraits`):

- `execution_kind` (BACKEND — in-proc `@Tool`-метод хендлера, включая коннекторы с внешними
  HTTP-вызовами внутри тул-сервиса: telegram/mcp/media; APP — push в канал подключённого приложения;
  LOOPBACK — исполняет вызывающий агент, цикл `/tool/check` + `/tool/result`). Читатель —
  `ConnectorService.pushToConnector`. Бывшая пара `execution_locus × transport_direction`
  кодировала эти же три случая; различие «наша инфра vs внешняя платформа» — информационное,
  живёт здесь, а не в данных.
- `definition_binding` (STATIC рефлексией/SPI / DYNAMIC из `connection_tools`/`connection_triggers`).
  Читатель — листинг (`ToolDefinitionService` + gRPC).

**Выводимые оси не декларируются.** Экземплярность — «пользователь приносит идентичность
экземпляра» — выводится в одной точке, `Connector.isInstanceBearing()` =
`credentialFields != null || execution_kind = APP`. В коде ось первично зафиксирована
дизъюнктными типами хендлеров (`InternalConnectorHandler` / `IntegrationConnectorHandler`);
согласованность двух фиксаций гарантирует fail-fast инвариант в `ConnectorBootstrap` (integration-
хендлер без credential-полей роняет старт — это ошибка моделирования, а не конфигурации).
Граница применимости деривации: появись backend-исполняемый коннектор с пользовательскими
экземплярами — экземплярность становится явной осью traits (миграция локальна). LOOPBACK считается
неэкземплярным по договорённости.

**Две роли connection** (по оси экземплярности):

- **Строка-режим** (внутренние: board/persist-memory/time/media/webchat/acp/skill-loader/tool-loader/
  subagents/agents, гипотетически wikipedia) —
  **одна на пользователя** (`ConnectionBindingService.ensureModeConnection`, find-or-create по
  `(connector_code, user_id)`, `full_code = code_userId`, `sub_code = null`, без секретов).
  «Внешний по сети» ≠ «внешний по модели»: media/wikipedia ходят во внешние API, но экземпляра,
  который приносит пользователь, у них нет.
- **Экземпляр** (telegram/mcp/app/ssh) — конкретный внешний объект: `sub_code` = его идентичность
  (username бота, URL сервера, `username@host:port` у SSH), секреты обязательны, строк сколько
  экземпляров.

**Владелец данных (identity scope)** — ось-знание, в данных не хранится (колонок
`identity_scope`/`scope_id` нет): правило воплощено в коде каждого коннектора и задокументировано
в его class-javadoc. Формулировка: *правило вывода владельца ресурса из личности вызывающего,
применяемое когда вызов не несёт явного адреса*. AGENT — вывести из агента (память: пространство =
`env.agentId`; time: задачи фильтруются по `env.agentId`), TEAM — из команды агента (board:
`env.agentId → team → board`; agents: `env.agentId → team`), «правила нет» — ресурс либо явно
адресован в вызове (сессия у webchat/acp, экземпляр у telegram/mcp/ssh), либо отсутствует (media).

Командные коннекторы независимы: у команды может быть подключён только `board`, только `agents`,
оба или ни один, и участие в каждом — его собственная привязка. Общее у них одно — круг, и он
считается в одном месте: `service/team/TeamCircleService` (`isMember`, `roster`, `participants` —
состав, суженный привязкой к подключению и пушем, той же выборкой, что у роутера). Коннектор, которому
нужен круг команды, берёт его оттуда, а не заводит свою проверку членства.

**Чек-лист нового коннектора** — два вопроса вместо заполнения полей:

1. *Оставь в env только userId и явные адреса вызова — что сломается?* Сломается → есть правило
   вывода владельца (AGENT/TEAM), зафиксируй его в коде и class-javadoc. Не сломается → правила нет.
2. *Пользователь приносит идентичность экземпляра (креды/регистрация приложения)?* Да →
   integration/app: экземпляры, явный bind. Нет → internal: строка-режим, доступ выдают скиллы.

| | владелец: агент | владелец: команда | правила нет |
|---|---|---|---|
| **Режим** (1/пользователя, скиллы) | persist-memory, time, sheets, skill-loader, tool-loader, subagents | board, agents | media, files, webchat, acp |
| **Экземпляры** (N, явный bind) | — | — | telegram, mcp, app, ssh |

Чувствительность к агенту бывает трёх видов, ось — только первый: вывод владельца из caller'а
(память); явный адрес в вызове — это канальный слой (webchat/acp: session → channel → agent);
использование `env.agentId` per-call (логи, снапшот инициатора) — есть у всех и осью не является.

**Динамические тулы/триггеры** экземпляра (MCP-серверы, подключённые приложения) — `connection_tools` /
`connection_triggers` (заменили прежний `mcp_tool` и `apps.tools/triggers` JSONB; схемы сырым
JSON-текстом для фиделити). Статические коннекторы тулы отдают рефлексией, в этих таблицах не
материализуются.

## Приложение (APP)

`app` — единственный код коннектора для всех приложений (desktop, Android, расширение браузера,
сторонний коннектор). Обработчика у кода нет: строка каталога `execution_kind = APP` описывает
исполнение push-сообщением в канал `app:{appId}`, а результат приходит отдельным HTTP-запросом.

- **Ключ — это `apps`**, а не описание приложения. Ключ создаётся без имени; `code` (вид приложения:
  `desktop`, `chromium`, `photoshop`), `title` и `version` объявляет сам клиент при линковке, и
  платформа не ведёт закрытого перечня. У строк, подключённых до появления блоков `app`/`skill`, в
  `code` лежит прежняя метка пользователя, пока клиент не пришлёт блок; признак —
  пустые `title`/`version`.
- **`full_code` нового подключения** вычисляется на первом линке с блоком `app`:
  `app_<slug(code)>`, при коллизии — `app_<slug>_2` (`FullCodes.slug` заменяет дефисы на подчёркивания:
  `my-app` → `app_my_app`). До линковки стоит placeholder `app_<appId>`. Уже подключённые приложения
  свой namespace не меняют: имена тулов запечены в ABAC-правила, историю вызовов и навыки.
- **Клиент объявляет каталог** `tools`/`triggers` и карту `skills`. Каталог заменяется целиком и
  зеркалится в `connection_tools`/`connection_triggers`; объявления навыков — в `connection_skills`
  (`docs/decisions/connection-skills.md`). Линковка идемпотентна и повторяется при каждом старте,
  поэтому оборвавшаяся связь не теряет навык. Legacy-блок `skill` обновляет только ключ `default`.
- **Навык приложения** — пользовательская копия объявления: имя `app-<code>` для `default`,
  `app-<code>-<key>` для остальных (суффиксы `-2`, `-3` при коллизии), принудительный
  `connectors: [app]`, категория `PLATFORM`, `disclosure = LAZY`, `is_public = false`,
  `language = NULL`. Пока `skills.updated_by = APP`, линковка обновляет текст, стартеры и описание и
  поднимает `Skill.version`; первая же правка пользователя (тело или только правила) ставит `USER`, и
  приложение пишет только `connection_skills`. Удалённая копия не воскрешается: уникальность
  `skills.connection_skill_id` включает soft-deleted строки.
- **Origin — селектор экземпляра.** `skills.connection_skill_id` выводит подключение через
  `connection_skills.connection_id`; `AgentSkillService.resolveInstances` разрешает требование ровно в
  него, форсирует ссылку при привязке к агенту и сужает `matches` мастера и
  `SkillSpecs.fitsConnection` — навык от app A не появится на странице app B и не подхватит его тулы.
  Привязка копии не открывает `agent_connections`: без привязки самого app-подключения она `NOT_BOUND`.
- **Удаление.** `AppService.deleteApp` сворачивает подключение и удаляет объявления и копии через
  `ConnectionSkillSync.deleteForConnection`; уже soft-deleted копия пропускается, иначе
  `SkillService.delete` ответил бы 404 и откатил удаление приложения.
  `DELETE /manage/connections/{id}` для APP делегирует в тот же путь — иначе строка `apps` и навыки
  остаются.

Решения и отвергнутые варианты — [../decisions/connection-skills.md](../decisions/connection-skills.md)
и историческая запись [../decisions/app-skills.md](../decisions/app-skills.md).

## Доступ агента (binding + политики)

Два уровня:

- **Binding** (`agent_connections`, M:N agent↔connection) — гейт доступности. Нет активной строки →
  коннектор агенту недоступен (даже если `connections`-запись есть). Отзывает его **только
  пользователь** — для любого вида коннектора: внешний адресуется id экземпляра, внутренний кодом
  (строка-режим материализуется на месте, `ensureModeConnection`). Выдаёт привязку пользователь через
  manage API, активный канал при создании (webchat/acp) и **привязка навыка — только для внутренних
  коннекторов**: строка-режим единственный легальный экземпляр, выбора нет, и привязка навыка —
  согласие. Внешний экземпляр навык не открывает никогда: он остаётся неудовлетворённым, пока
  пользователь не привяжет инстанс. Удаление навыка привязку не снимает: один грант делят несколько
  навыков, канал и пользователь
  ([skill-binding-opens-internal-connectors.md](../decisions/skill-binding-opens-internal-connectors.md)).
- **Ссылка навыка** (`agent_skill_connections`, на связке агент↔навык) — *какой именно* инстанс имеет
  в виду навык: `(agent_skill_id, connector_key) → connection_id`, уникально. Ключ — это ключ требования
  из объявления навыка (`skills.connectors`, JSONB; `ConnectorRequirement`): по умолчанию равен коду, а
  отличается, когда навыку нужны два экземпляра одного коннектора (два MCP-сервера). Доступа ссылка не
  даёт — это ответ на вопрос «какой из двух телеграмов», которого раньше не существовало: внутренние
  привязывались сами (инстанс один на пользователя), внешние навык привязать не мог вовсе и молча не
  работали. Для внутренних код заполняет сервер (`ensureModeConnection`, легальный кандидат один);
  для внешних без выбора строки нет — навык привязывается неудовлетворённым (так создаётся агент из
  пресета), и закрывает его мастер или фолбэк по `params`. Отсюда признак **«навык удовлетворён»** = у каждого объявленного ключа
  есть **хотя бы один** пригодный инстанс: привязан к агенту, авторизация жива и у DYNAMIC-коннектора
  он принёс хоть что-то — тул или триггер. **Неудовлетворённый скилл агенту не отдаётся вовсе** — иначе его тело обещало бы тулы, которых
  в контексте нет, — но с версии 2026-09-13 он не исчезает молча: в каталоге `<skills>` остаётся
  строка со `status: unavailable` и `blocked_by` (`AgentSkillService.RequirementState`:
  `NOT_CHOSEN`, `NOT_BOUND`, `UNAUTHORIZED`, `NO_CAPABILITIES`, `UNKNOWN_CONNECTOR`), чтобы агент мог сказать
  пользователю, чего ему не хватает. Ту же причину читают мастер привязки (`SkillConnectorStatus.state`)
  и `platform.list_agent_skills` — считается она один раз, в `AgentSkillService.gate`. Тул-гейт `RunContextService` работает по
  конкретным коннекшенам этих скиллов, а не по кодам: два телеграма больше не протекают друг в друга.
  Объявленный ключ **без своей ссылки** разрешается в привязанные инстансы кода, чья открытая часть
  (`connections.params`) содержит все пары `params` требования (`ConnectorRequirement.fits`; у MCP это
  URL сервера), и во все привязанные инстансы кода, когда `params` нет. `sub_code` в этом не участвует. Это не временная мера под легаси: состояние возникает
  всякий раз, когда автор добавляет коннектор в уже привязанный навык, — и решено оно так, чтобы
  работающий агент не сузился молча. Цена известна: для внешнего коннектора без `params` и с двумя
  инстансами навык получит оба, а статус покажет первый.
- **Требование навыка** несёт больше, чем код (решение —
  [../decisions/skill-connector-requirements.md](../decisions/skill-connector-requirements.md)):
  `params` — несекретные поля формы интеграции, которыми мастер подключения предзаполняет создание
  экземпляра; `tools`/`triggers` — правила доступа (`allow` xor `deny`). Правила **советующие**:
  `SkillPolicySync` пишет их строками `agent_connection_policies` с `source = skill:<id>` при привязке
  навыка, замене ссылок и `refresh` (для последнего это сброс к правилам автора), снимает при отвязке;
  чужая строка на том же `(kind, name)` — конфликт, возвращается в статусе и не трогается; `PATCH`
  правила пользователем стирает `source`. План привязки для мастера —
  `GET /manage/agents/{id}/skills/plan?skillId=`: по требованию — подходящие коннекции (тем же правилом
  по `params`), поля формы, строки правил; порядок шагов мастера — создать коннекцию →
  привязать к агенту → привязать навык, потому что правила ложатся на существующую привязку.
- **Навыки для подключения** — обратный вопрос: `GET /manage/skills/?connectionId=…&scope=ALL`. Отбор
  делает SQL-функция `skill_fits_connection(connectors, connector_code, params)` — то же правило, что
  `ConnectorRequirement.fits`, вторая запись; согласованность держит общий набор случаев
  (`ConnectorRequirementTest`). Тул `platform.list_skills` принимает тот же `connectionId`.
- **Политики** (`agent_connection_policies`) — уточнение поверх binding. Модель **дефолт-allow**: при
  наличии binding тул/триггер разрешён, если нет правила. Прецеденс при разрешении `(kind, name)`:
  точное имя > binding-wide (`name IS NULL`) > дефолт-allow (числового priority нет — одно активное
  правило на `(binding, kind, name)`). `params_filter` победившего правила применяется на месте вызова:
  `TOOL` — аргументы (`AgentToolCallService`), `TRIGGER` — параметры события (`TriggerRouterService`).
  Покрывает deny-list (точечные DENY) и allow-list (binding-wide DENY + точечные ALLOW).

`ConnectionAccessEvaluator` — единая точка: `evaluate(agentId, connectionId, kind, name)` → гейт по
binding + прецеденс. `connection_id` тула/триггера = `connections.id`. Листинг доступного агенту
(`AgentService`) — объединение тулов/триггеров привязанных экземпляров за вычетом DENY.

**Каналы** — слой «как» (`channels.connection_id` → экземпляр). Создание канала гарантирует binding на
источник и reply-экземпляры; chat-filtering хранится в `channels.input_filter` и применяется в
`ChannelRouteResolver` (не в ABAC). Удаление канала binding не трогает.

`ChannelHandler.contributesPromptTools()` — канал приносит тулы своего коннектора в контекст
DIALOGUE-рана мимо скилл-гейта (`requiredConnectors` в `RunContextService`): семантика «канал
приносит тулы», пока разговор идёт из него. Используется ACP-каналом для IDE-тулов (fs/terminal) и
session-scoped MCP-тулов (проброшенных из IDE), чтобы не требовать ручного скилла на каждого агента.

**Roadmap — `channelOnly` коннекторы/коннекшены (не реализовано).** Сейчас тулы ACP-коннектора
(fs/terminal/session-MCP) технически видны в контексте любого DIALOGUE-рана этого агента, а не только
IDE-канала, — ограничение держится на том, что они существуют лишь пока жив ACP-сессия
(session-scoped, in-memory). Идея — явный флаг на коннекторе/коннекшене «тулы доступны только из
своего канала» (channelOnly), чтобы разграничение было декларативным, а не следствием эфемерности.
Полезно и для других канал-специфичных тулов (напр. reply-тулы). Продумать: где хранится флаг
(capabilities коннектора vs поле connection), как его учитывает `RunContextService.collectTools`, и
не дублирует ли он `contributesPromptTools`.

## SPI (`connectors/core`)

SPI — композиция: identity-ядро + capability-интерфейсы, которые фасад реализует à la carte.

```
ConnectorHandler                — identity: connectorCode/Name, capabilities
├── IntegrationConnectorHandler — + getCredentialFields, validateCredentials, webhooks (setup/remove/normalizeInbound/validate)
└── InternalConnectorHandler    — маркер (без credentials)

Capability-интерфейсы (реализуются по необходимости):
ToolProvider     — getTools, getTools(ctx), executeTool, sessionScopedTools, usageMode(toolName)
TriggerProvider  — getTriggers
JobProvider      — getJobs, getJobs(ctx), executeJob
PromptBlockProvider  — promptBlocks(ctx) → List<PromptBlock>
ViewProvider     — readView(ctx, uri), toViewResult(output) — вью MCP Apps
  └── ClasspathViewProvider — страница внутреннего коннектора из views/<code>/<name>.html
```

Потребители достают capability через `findCapability(code, X.class)` (листинги, `Optional`) или —
на execution-путях, где handler уже получен из registry — статическим
`ConnectorRegistry.capability(handler, X.class)` (бросает `ConnectorException`).
Коннектор без capability — валидное состояние: нет тулов/тасок/триггеров — интерфейс просто
не реализуется (webchat реализует только `TriggerProvider`).

**`PromptBlockProvider`** — блоки контекста для LLM-промпта агента: собираются при подготовке
контекста рана по каждой активной привязанной connection. `PromptBlock`:
`{name, placement: SYSTEM|USER, content, attrs, stable}` — `name`/`attrs` становятся XML-тегом у
рендерера на воркере, `stable` — подсказка порядка (стабильные раньше, дружелюбно к prompt-кэшу).
Инвариант: блок O(1) от объёма данных коннектора; растущие листинги — через тулы, не блоки.
Пример — persist-memory: cold-память → SYSTEM-блок `memory` (attr `version` для CAS в
`update_memory`), hot-заметки → USER-блок `memory_notes`.

**`ViewProvider`** — вью (страницы MCP Apps), на которые ссылаются тулы через `ToolUi.resourceUri`:
отдаёт страницу по `uri` и приводит вывод своего тула к `CallToolResult` для вью. Какие `uri` читать и
какие тулы звать, решает `AgentViewService` по каталогу агента. Внутренний коннектор реализует
`ClasspathViewProvider` — страница `ui://<code>/<name>` лежит в `resources/views/<code>/<name>.html` и
едет с деплоем, — а тул ссылается на неё `@Tool(view = "ui://<code>/<name>")`. Вью вешается только на
тул показа, и имя его начинается с `show_` (`show_memory`, `show_sheet`, `show_time_settings`);
читающие тулы вью не несут — иначе каждый вызов чтения открывал бы свою панель. Правило стережёт
`ViewToolNamingTest`. Тулам, которые зовёт
сама страница, нужна видимость `ToolVisibility.VIEW`. См.
[../decisions/connector-views.md](../decisions/connector-views.md).

**Настройки коннектора на привязке.** Настройка, которую читает один коннектор, живёт на привязке
агента: `agent_connections.settings jsonb`, схема — record коннектора, чтение и запись — только через
`ConnectorSettingsService.get/save(agentId, connectionId, …)`. Чтение мягкое (нет привязки или ключа —
значение по умолчанию, лишний ключ игнорируется), запись принимает сам record. Первая такая настройка —
пояс `time` ([../connectors/time.md](../connectors/time.md)). Самоправку настроек агентом стережёт
`OwnerRequestGuard`: ран от `webchat`/`acp` или вызов без рана по ключу агента.

**Директивы контекста триггера (`ContextDirectives` в `TriggerSpec`).** Триггер статически
декларирует, какой контекст нужен его рану, — overlay поверх route-пресета `ContextSpec`
(DIALOGUE/DIALOGUE_EVENT/SYSTEM_TRIGGER выбирает маршрут, коннектор его не знает — кроме флага
`TriggerSpec.continuesConversation`, которым событие говорит, что продолжает разговор; `null`-поле = «как в базе»),
накладывается один раз в `EffectiveContext.of` при сборке (`RunContextService`). Поля двух классов
риска:

- **trust** — `presentation=PROMPT` + `promptParam` (событие рендерится trusted-текстом из
  `data[promptParam]` вместо untrusted-JSON; легитимно только когда payload собирает наш код —
  `time.due`) и `guidance` (trusted user-блок перед блоком события; статическая константа кода,
  без интерполяции данных). PROMPT разрешён только internal-коннекторам — fail-fast guard в
  `ConnectorBootstrap`.
- **scope** — `skillTools` (собирать ли тулы скиллов), `ownConnectionTools` (тулы connection
  события — именно этой connection, не всех экземпляров кода), `historyLimit` (окно истории,
  `0` — без неё). Меняют объём контекста, не доверие.

Источник директив — **только код** (`TriggerProvider.getTriggers()` через registry): динамические
декларации (`connection_triggers` приложений/MCP) и payload события в резолве не участвуют —
незнакомый триггер получает базовый пресет (default-safe). Потребители: `time.due`
(PROMPT+guidance+ownConnectionTools), memory-триггеры (`skillTools=false`, `ownConnectionTools=true`,
`historyLimit=0` — материал уже в `data`, тела подошедших скиллов остаются: memory-скилл и есть
инструкция обработки), board-триггеры `task_created`/`task_changed` (guidance+`ownConnectionTools=true` —
событие доски действуемо её тулами без скилла; `task_changed` несёт снапшот задачи и дискриминатор
`change: status|comment|edited` — плоский, чтобы фильтроваться ABAC `params_filter`; при правке
со сменой статуса приоритет у `status`, полный список — `changedFields`).

Коннектор состоит из двух классов:

- **`<Name>ConnectorService`** — фасад: implements `IntegrationConnectorHandler`/`InternalConnectorHandler`
  + нужные capability-интерфейсы, extends `BaseConnectorHandler` (даёт `ToolProvider` + `JobProvider`
  рефлексией). Содержит метаданные, credentials/webhook-логику. Identity-часть — `connectorCode()`,
  `connectorName()`, `connectorDescription()` (фраза для каталога подключений: что коннектор даёт
  пользователю, а не как устроен внутри), `traits()`; всё это бутстрап персистит в `connectors`.
- **`<Name>ToolService`** — методы с собственной MCP-совместимой `@Tool` (`name`/`title`/`description`/
  `annotations`/`_meta`); параметры описываются `@ToolParam`. `getTools()` отдаёт `ConnectorToolSpec`
  (MCP): `inputSchema`/`outputSchema` строятся рефлексией (`ToolSchemaReflector`, без сторонних библиотек),
  `annotations` — поведенческие хинты (`readOnlyHint`/`destructiveHint`/`idempotentHint`/`openWorldHint`,
  пессимистичные дефолты). Долгие тулы декларируют `@Tool(timeoutSeconds=…)` — бюджет ожидания
  результата воркером (кламп 30 мин; `0`/не задан → дефолт воркера `agent.tool.poll-timeout`, 60s);
  бюджет ограничивает только ожидание, выполнение на бэке не отменяется. Методы с `@Job` — **декларативные** фоновые задачи: аннотация несёт расписание
  (`type`, `intervalSeconds`/`cron`/`zone`, `spreadSeconds`, `timeoutSeconds`), на материализации экземпляра reconcile-синк
  заводит на каждую строку `connector_jobs` (`kind=SYSTEM`, по одной на connection_id). `@Job` всегда скрыт от
  LLM (нет в `getTools()`, недоступен через `executeTool`) — это фоновый процесс, а не тула.
  Скрытую **цель динамического диспатча** (строки `kind=AGENT`, напр. `time.fire`) `@Job` помечать нельзя
  (reconcile завёл бы её как SYSTEM без агента-инициатора) — для этого обычный `@Tool(visibility = {})`:
  его никто не вызывает, но он остаётся целью `executeJob`. Видимость вообще — `@Tool(visibility)`,
  по умолчанию `{MODEL}`; `APP` делает тул вызываемым из вью коннектора, а листинги
  (`ToolDefinitionService.getTools`) фильтруют по аудитории `MODEL`/`VIEW`/`ALL`.

Тулы коннектора статичны и привязаны к `connectorCode` (строятся рефлексией один раз). Исключение —
**динамические коннекторы** (MCP, см. ниже): набор тулов per-instance и открывается в рантайме. Для них
`ToolProvider` даёт context-aware перегрузку `getTools(ConnectorEnv)` (дефолт — те же статические `getTools()`);
`RunContextService` зовёт её с окружением экземпляра при сборке контекста рана — без спец-кейсов в воркере.
Второе исключение — **сессионные тулы** (`sessionScopedTools() = true`, сейчас только `acp`):
они работают лишь внутри живой сессии своего prompt-канала, поэтому `RunContextService` не кладёт их
в контекст чужого рана, даже если скилл объявил коннектор требуемым. Листингов это не касается —
каталог и редактор ABAC-политик показывают тулы всегда.

Воркер получает доступные агенту тулы и их тип одним `GetRunContext`: экземпляры уже собраны
`RunContextService` из привязок `agent_connections` → `connections`, а `connectorCode` тула приезжает
в `ConnectorToolSpec` для маршрутизации `ExecuteTool`. Отдельного листинга экземпляров у протокола нет.

**Именование тулов и триггеров (единая форма).** Хранимое имя (`@Tool(name=…)`, ключи `getTriggers()`,
`@Job`) — **голый локальный идентификатор** в `snake_case` без префиксов: `schedule`, `get_tasks`,
`message_received`, `consolidate`, `consolidation`. Глобальную уникальность для LLM даёт `namespace`, который бэк
выводит на экземпляр: `connector_code` для контекстных синглтонов (time/board/persist-memory — у агента ровно
один) и `full_code` для multi-instance (`mcp_context7`, `telegram_<bot>`). Воркер строит agent-facing имя как
`{namespace}.{name}` (`time.schedule`, `persist-memory.save_memory_note`, `mcp_context7.resolve-library-id`),
а на `executeTool`/маршрутизации возвращает голое `name` — namespace только для показа. Тулы и триггеры
именуются **одинаково**; различаются `PolicyKind` (TOOL/TRIGGER), поэтому префикс `trigger.` не нужен.

`BaseConnectorHandler` — единственный reflection-диспатчер: маппит `Map<String,Object> args` на параметры
метода по именам, привязывает `ConnectorEnv` через ThreadLocal (`ConnectorEnvHolder`, set/clear
только в базовом классе). `executeJob` диспатчит в **любой** `@Tool`-метод — задача может быть «вызовом
тулы по расписанию» (строка `connector_jobs` c `name` = имя тулы и `args` = её аргументы).

`ConnectorEnv`: `connection_id` (= `connections.id` строкой; internal — `null`), `userId`, `agentId`,
`runId` (ран-инициатор `agent_runs.id`; `null` вне tool-use потока рана — джобы/webhooks/listing;
приходит из `tool_call_logs.run_id`, нужен учёту media-usage для привязки к рану), `channelId`,
`sessionId`, `credentials` (склейка `connections.params` и секрета по `secret_id` из
`ConnectionCredentialStore`), `webhookSecret`. Собирается
только в `ConnectorEnvFactory`.

Исключения: внутри коннекторного слоя — только `ConnectorException` (его сообщение безопасно отдаётся
агенту в error tool-result). `*StatusException` — строго на HTTP-границе
(`ConnectorRegistry.findHandler(...).orElseThrow(...)`).

Существующие коннекторы: `integrations/telegram/` (TelegramConnectorService + TelegramToolService,
декларативная таска `telegram.long_poll` в polling-режиме), `internal/board/` (BoardConnectorService +
BoardToolService), `internal/time/` (TimeConnectorService + TimeToolService — текущее время +
планирование отложенных задач агента, см. [«Планирование задач агентом»](#планирование-задач-агентом-time)),
`integrations/mcp/` (MCP-коннектор к удалённым серверам, см. [«MCP-коннектор»](#mcp-коннектор)),
`internal/webchat/` (чат с агентом из фронта; scope `USER` — одна connection на пользователя, без
тулов/джоб, см. `docs/connectors/webchat.md`), `internal/astro/` + `internal/divination/`
(астрология по эфемеридам и Матрица/нумерология/Таро для пресета «Астролог», см.
`docs/connectors/astro-divination.md`), `internal/media/` (MediaConnectorService + MediaToolService —
«модель как инструмент»: `gen_image`/`edit_image`/`combine_images`/`read_image` чужой моделью, выбор
модели и ключи — в `service/llm/media/MediaInferenceService`, см. `docs/connectors/media.md`),
`internal/sheets/` (таблицы агента с объявленной схемой: фильтры и сводки по любой колонке,
PNG-графики, импорт/выгрузка xlsx/csv, см. `docs/connectors/sheets.md`), `internal/web/`
(`web_search` через Yandex Search API с платформенным ключом и `web_fetch` — страница в markdown,
поставщик выдачи, извлечение текста и конвертер — заменяемые бины, см. `docs/connectors/web.md`),
`integrations/ssh/` (`SshConnectorService` + `SshToolService` — одна тула `run_command` на сервере,
подключённом по SSH, с закреплённым host-key fingerprint и запретом повторного исполнения, см.
[../connectors/ssh.md](../connectors/ssh.md)).

### MCP-коннектор

`integrations/mcp/` — универсальный коннектор к удалённому MCP-серверу (транспорт **Streamable HTTP**,
auth — статический Bearer-токен/произвольные заголовки либо OAuth, см. ниже). Особенность: тулы
**динамические и per-instance** — каждый экземпляр (строка `connections` = `url` + auth в `secrets`)
отдаёт свой набор через `tools/list`. Поэтому
`McpConnectorService implements IntegrationConnectorHandler, ToolProvider, JobProvider, ViewProvider` напрямую
(без `BaseConnectorHandler` и `@Tool`-методов; единственная джоба — обновление OAuth-токена):

- `getTools()` пуст (статических тулов нет); тулы экземпляра читает из `connection_tools` сам
  `ToolDefinitionService`, как у любого DYNAMIC-коннектора. Сырой `_meta` тула хранится в
  `connection_tools.meta`, из него при чтении выводится `ui` (вью и видимость MCP Apps).
- `validateCredentials` = `initialize` + `tools/list` в одной сессии (доступность + **проверка токена**):
  `initialize` сам по себе ничего не доказывает — сервер вправе ответить на него без авторизации (Яндекс
  отвечает 200 и с мусорным токеном), а 401 прилетает только на `tools/list`. `identifier` = URL сервера
  (канонический ключ экземпляра, идёт в `sub_code`).
- `executeTool` проксирует в `tools/call`; путь исполнения (`ToolExecutionService`, свежие credentials по
  `connection_id`) — общий, без изменений.
- `readView` — `resources/read` страницы вью (клиент объявляет расширение `io.modelcontextprotocol/ui`),
  см. [../decisions/connector-views.md](../decisions/connector-views.md).

**SSRF-guard.** URL задаёт пользователь, а запрос делает бэкенд — цель проверяется общим гардом
исходящих вызовов (`PublicOnlyHttp`, см. [outbound-http.md](outbound-http.md)): перед каждым
обращением (`listTools`/`tools/call`/`readResource`, единый чокпоинт `McpClient.openSession`) и, что важнее,
внутри резолвера имён самого клиента. Флаг `app.net.allow-private-targets` (default `false`) снимает
проверку для локальной разработки.

**Кэш `connection_tools`** (per-connection, сырые JSON-схемы текстом для фиделити произвольной JSON Schema —
`JsonSchema` сохраняет нестандартные ключевые слова через `@JsonAnySetter`). Синк — `McpToolDiscoveryListener`
(AFTER_COMMIT, аналог `ConnectorIdentityListener` для тасок): на create/modify — ре-дискавери `tools/list` →
upsert + удаление пропавших; на delete — чистка по connection_id. Сетевой `tools/list` (`discover`) отделён от
записи в БД (`reconcile`), чтобы не держать транзакцию на время сетевого вызова.

Manage-API: `POST /manage/integrations/credentials/{id}/test` — единый «тест интеграции»: валидация
credentials (для всех типов — доступность/auth платформы) + для MCP синхронная пересборка кэша тулов
(возвращает `toolsDiscovered`/`toolsError`, не роняя сам тест). Тулы экземпляра (для UI политик) —
`GET /manage/integrations/credentials/{id}/tools/`: отдаёт через `ToolDefinitionService` (MCP — из кэша,
статические коннекторы — их штатный набор), без спец-кейсов.

ABAC: доступ к MCP-серверу — binding агента на его connection; правила `agent_connection_policies`
скоупятся по `(binding, kind, name)`, имена тулов берутся из `connection_tools`. Периодический refresh по
расписанию, MCP `prompts` и `resources` помимо страниц вью — вне scope (YAGNI).

**OAuth** (подпакет `integrations/mcp/oauth/`, решение — [../decisions/mcp-oauth.md](../decisions/mcp-oauth.md)).
Режим определяется не настройкой, а поведением сервера: `validateCredentials` получает 401, разбирает
`WWW-Authenticate` и идёт искать сервер авторизации — сначала `resource_metadata` из заголовка, затем PRM
по двум well-known, затем легаси-корень origin самого сервера. Не нашли — коннекция не создаётся, но
статический токен по-прежнему работает. Нашли — коннекция рождается в `auth_status = PENDING_AUTH`, а
добытое (issuer, эндпойнты AS, канонический `resource`, выбранный scope) едет в её секрет через
`IntegrationValidationResult.derivedCredentials`.

Идентификация клиента: CIMD, если сервер объявляет `client_id_metadata_document_supported` и задан
`app.connectors.mcp.oauth.client-id`; иначе DCR, если есть `registration_endpoint` и включён
`dcr-enabled`; иначе отказ с предложением статического токена. CIMD stateless и принадлежит
установке, DCR-клиент живёт в секрете коннекции вместе с грантом (`oauth_client_*`), клиент текущей
попытки — в `oauth_flow_client_*`; отдельной таблицы регистраций нет
([../decisions/mcp-oauth-dcr.md](../decisions/mcp-oauth-dcr.md)). Публичных эндпойнтов у флоу нет:
браузер возвращается на страницу фронта, а завершает `POST /manage/connections/oauth/complete` —
обычный аутентифицированный вызов, и он же привязывает грант к тому, кто его начал. Токены живут в
том же секрете, срок истечения — колонкой `oauth_expires_at`; обновляет их только джоба
`oauth_refresh`, а 401 посреди `tools/call` переводит коннекцию в `AUTH_EXPIRED` и отдаёт агенту
ссылку на переподключение.

### Пресеты подключений MCP

Каталог готовых подключений — [../decisions/connector-presets.md](../decisions/connector-presets.md).
Файлы `mcp/servers/*.json` копируются в `seed/connectors/mcp/`; `ConnectorPresetBootstrap` читает их
при старте и пишет проекцию в `connector_presets` + `connector_preset_texts`. В базе только то, что
читают карточка, форма и фильтр: имя/описание (EN + перевод), иконка, категория, юрисдикция,
`params` (у MCP — `url`), `identity`, оверрайды полей, заголовки, поддерживаемые `auth_methods` и
один код `availability`.

Входы probe (`status`, транспорт, handshake, CIMD/DCR) колонками не становятся: сид сводит их в
`auth_methods` и `availability`. Форма собирается на чтении из декларации коннектора и оверрайдов
пресета (`PresetFormAssembler`), поэтому изменение `credentialFields` коннектора не требует
пересида. Manage- и публичный каталоги используют один `ConnectorPresetQueryService`; публичный
ответ не содержит форму и `identity`. Создание подключения не меняется: фронт подставляет значения
из `form` в обычную форму и отправляет стандартный `POST /manage/connections/`.

## Тексты коннектора и язык инсталляции

`connectorName()`/`connectorDescription()` — тексты каталога подключений, они на глазах у пользователя,
поэтому локализуются под `app.content.language` (см. [content-language.md](content-language.md)). Механизм — `ConnectorTexts`
поверх `seed/texts/<lang>/connectors.properties` с ключами `<code>.name`/`<code>.description`; накладывается
в `ConnectorBootstrap.upsertConnector` и `upsertStatic`. Русский остаётся в коде и служит последним
фолбэком — файла для языка-первоисточника нет намеренно, иначе один и тот же текст лежал бы в двух
местах и разъезжался. Каталог перезаписывается на каждом старте, поэтому смена языка доезжает до БД
без миграции; `ConnectorTextsTest` требует перевод для каждого зарегистрированного кода.

`ContextDirectives.guidance` — инструкция реакции на событие, то есть **поведение**, а не подпись:
от формулировки зависит, ответит агент в пустоту или комментарием на доске. Поэтому она локализуется
отдельным бандлом `seed/texts/<lang>/prompt.properties` (`PromptTexts`, ключ
`connector.<code>.<trigger>.guidance` с фолбэком на `connector.<code>.guidance` — коннектор с одной
инструкцией на несколько событий, как board, держит её в одном ключе). Резолв — в `RunContextService`
на сборке блока, а не в самих коннекторах: `ContextDirectives` объявляются статическими константами,
где Spring-бинов ещё нет. Русский первоисточник остаётся в коде фолбэком.

**Декларации тулов пишутся по-английски и бандла не имеют** — `@Tool(description)`, `@ToolParam`
(включая значения-примеры внутри них) и `TriggerSpec.description`. Это стандарт, а не текущее
состояние: их читает модель, а не пользователь, поэтому русский в декларации остался бы русским и на
EN-инсталляции.

`@Tool(title)` **не используем**. Единственным его пользователем был `sheets` (12 русских подписей,
уходивших и в UI-листинги, и агенту через `ConnectorToolSpec.title`) — при 57 тулах без подписи это
делало листинг разнородным, а сами подписи были единственным русским в слое. Подписи тулов для UI —
отдельная нерешённая задача: если они нужны, то у всех коннекторов и с переводом, а не у одного.

Если когда-нибудь понадобится переводить сами декларации: `BaseConnectorHandler` строит `toolSpecs` в конструкторе через
`ToolSchemaReflector` (`@UtilityClass`, статические методы), поэтому язык надо протаскивать либо в
конструкторы коннекторов, либо в резолв у потребителей (`ToolDefinitionService`, `RunContextMapper`,
`AcpSessionRegistry`). Полезное уточнение к оценке: `@ToolParam` читается в рефлекторе **в одном
месте** — дальше по рекурсии `schemaFor` идёт уже готовая строка.

Единственный путь, которым русский текст тула может дойти до пользователя, — пересказ
`get_connector` platform-агентом, и английский `platform`-скилл велит ему пересказывать, а не
цитировать.

## Выполнение

- **Тулы**: `AgentToolCallService` → ABAC → `ToolCallLog` → `ConnectorService.pushToConnector` →
  `execution/ToolExecutionService` (`@Async`): по типу хендлера собирает Context (integration —
  свежие credentials по `log.connectionId`), вызывает `executeTool`, пишет результат в лог и доставляет агенту.
  Платный тул (`ToolProvider.usageMode` = `BILLABLE`) проходит через `ToolUsageGate`: квота
  проверяется до вызова, списание — после успеха; `LLM` и `FREE` `ToolUsageGate` не трогает
  ([usage-accounting.md](../decisions/usage-accounting.md)).
- **Задачи**: `jobs/ConnectorJobScheduler` (`@Scheduled` 1s) атомарно claim'ит готовые строки
  `connector_jobs` (`FOR UPDATE SKIP LOCKED`, lease = `now + timeout_seconds`), исполняет в virtual
  threads через `jobs/JobExecutionService` вне транзакции. `JobExecutionService` реконструирует
  полный `ConnectorEnv` из строки (`connection_id` + `user_id` + `agent_id`), поэтому задача исполняется
  с контекстом инициатора — так же, как если бы агент вызвал тулу сам.

## connector_jobs

`type`: `ONETIME` (успех → `COMPLETED`), `PERIODIC` (`config.intervalSeconds`; 0 = немедленный
повтор, long-poll), `CRON` (`config.cron`/`zone`). Ошибка любой задачи → retry через 60s в `last_error`.

**Разброс cron'а (`@Job(spreadSeconds)`).** Cron прикалывает строки всех подключений установки к
одной секунде, и она просыпается разом — заметно на CPU, а у задач с раном модели ещё и на токенах.
Поэтому у задачи, которой важен темп, а не момент («ночью», «раз в час»), объявляется окно, и
экземпляр выбирает внутри него свою секунду: `ConnectorRegistry.declaredJobs` — единственное место,
через которое идут оба писателя строк, — считает смещение от `connections.id` и подставляет в
`config.cron` уже сдвинутое выражение, оставляя объявленное в `config.baseCron`. Шедулер о разбросе
не знает: он по-прежнему разбирает то, что лежит в `config.cron`.

Смещение **детерминированное**, а не случайное: стартовый ресинк перечитывает декларацию, и
разыгранное заново уводило бы задачу по окну на каждом деплое. Окно применимо только к выражению,
называющему точку в периоде (целые секунда/минута/час, окно внутри тех же суток) — остальное падает
на старте в `ConnectorBootstrap`. Момент, который обещан человеку («сводка в 9:00») или продиктован
внешним миром, окна не получает — `spreadSeconds` по умолчанию `0`. Динамические задачи агента
(`time.schedule`) собирают `JobSpec` руками и разбросу не подлежат по построению.
Crash recovery — по истечении `lease_until` строку подхватывает любая нода. `user_id` (NOT NULL) — владелец;
`agent_id` (nullable) — инициатор динамической задачи. `args` — аргументы метода; контекст инициатора
не в `args`, а в колонках (`connection_id`/`user_id`/`agent_id`).

Категории строк различает явный дискриминатор `kind`:

| `kind` | `connection_id` | `agent_id` | уникальность | пишется | живёт |
|---|---|---|---|---|---|
| **SYSTEM** — декларативная (интеграция) | id credentials | `null` | бизнес-ключ `(connector_code, connection_id, name)`, partial unique `WHERE kind = 'SYSTEM'` | listener sync из `getJobs(ctx)` | до удаления интеграции |
| **AGENT** — динамическая | connection_id tool-вызова (может быть `null`) | id агента-инициатора | нет — идентифицируется `id`, дубли легитимны | тула коннектора (напр. `time.schedule`) → `ConnectorJobService.schedule(...)` | до срабатывания (`ONETIME`→`COMPLETED`) / отмены |
| **USER** — пользовательская | — | целевой агент (если адресная) | нет | manage-API (зарезервировано, ещё не реализовано) | — |

Уникальность бизнес-ключа — инвариант reconcile-синка SYSTEM-строк (`findByBusinessKey` →
`Optional`); пересинк деклараций (`syncIdentity`/`deleteStale`) не трогает чужие `kind`. Удаление
интеграции (`deleteByConnectionId`) сносит все строки connection_id, включая динамические — без credentials
они неисполнимы.

`paused_at` — пользовательская пауза: пока поле не `NULL`, scheduler строку не подхватывает
(`claimReady` фильтрует). Отдельное поле, а не значение в `status`: переходами
`PENDING`/`RUNNING`/`COMPLETED` владеет scheduler, и pause внутри `status` гонялся бы с ними;
пересинк деклараций паузу тоже не сбрасывает.

Пользовательское управление — `/manage/connector-jobs/**` (list, pause/resume, delete для
USER/AGENT; схемы — в OpenAPI, `/control/manage/connector-jobs`). Lifecycle-чистки: удаление
агента сносит все его задачи (`deleteByAgentId`); тула `time.cancel_scheduled` удаляет только
`kind = AGENT` — задачу, созданную пользователем для агента, тулой отменить нельзя.

`ConnectorJobService.schedule(...)` вставляет строку с будущим `next_run_at` (первое срабатывание),
`findActiveByAgent`/`cancel` — list/отмена по `(connector_code, user_id, agent_id)` с проверкой владельца.

### Планирование задач агентом (time)

`internal/time` даёт агенту тулы поверх этого механизма:

- `time.schedule(prompt, delaySeconds|intervalSeconds|cron[,zone])` — вставляет динамическую строку
  (`ONETIME`/`PERIODIC`/`CRON`), `name = time.fire`, `args = {prompt}`; в строку снимаются `channel_id`
  и `session_id` prompt-канала вызова. Возвращает `id`.
- `time.scheduled_tasks` / `time.cancel_scheduled(id)` — список/отмена своих задач.
- `time.fire` — скрытая (`@Tool(visibility = {})`) цель диспатча: на срок порождает триггер
  `due` (agent-facing `time.due`, data `{prompt}`), адресованный агенту-инициатору через `TriggerAudience`;
  снимки канала/сессии уезжают проактивными `progress`/`answer`-ссылками. Сессию перерезолвливает
  `ChannelRouteResolver`: снапшот, пока открыт, иначе активная сессия канала (симметрично фолбэку
  outbound-доставки) — ран напоминания получает историю, партицию и персист этой сессии.
  По `ContextDirectives` триггера промпт рендерится **trusted**-блоком `trigger_prompt` (авторство —
  сам агент) с guidance-преамбулой, а тулы time-connection доступны без скилла (`ownConnectionTools`).

Доставка: `TriggerRouterService.routeTrigger(userId, trigger)` (единая точка входа; `routeWhTrigger`/
`routeAppTrigger` — тонкие обёртки) сужает кандидатов до audience (агент-инициатор), затем применяет
ABAC. Модель — **дефолт-allow при binding**: напоминание доставляется, потому что у агента есть активный
binding на time-коннектор (его заводит сам time-скилл) — отдельная ALLOW-политика не нужна и не
создаётся, явное правило требуется лишь для **DENY**. Нет binding'а (скилл не привязан) — доставки нет.

## Lifecycle

- События `ConnectorCreatedEvent/ConnectorModifiedEvent (connectorCode, connection_id, userId)` и
  `ConnectorDeletedEvent (connectorCode, connection_id)` публикует `IntegrationService`
  (create/enable, updateCredentials, delete/disable). `userId` → `connector_jobs.user_id`.
- `ConnectorIdentityListener` (AFTER_COMMIT) превращает их в **декларативные** строки `connector_jobs`
  из `JobProvider.getJobs(ctx)` (коннектор без `JobProvider` тасок не имеет): created и modified →
  sync (upsert + удаление stale), deleted → delete by connection_id. Created тоже синхронизирует, а не
  только добавляет: переавторизация публикует его для инстанса, у которого строки уже есть, и
  декларация могла сузиться. Касается только интеграций; динамические задачи агента сюда не попадают.
  `getJobs(ctx)` — поэкземплярная декларация (по умолчанию равна `getJobs()`), достаётся через
  `ConnectorRegistry.declaredJobs`; её же спрашивает стартовый ресинк (`resyncSystemJobs`) по каждой
  SYSTEM-строке и сносит те, что инстанс больше не объявляет. Так MCP заводит `oauth_refresh` только
  коннекциям с записанным сроком гранта, а строки статических коннекций, заведённые до этого правила,
  и строки удалённых коннекций уходят на первом старте. Декларация в ресинке не должна бросать: он
  идёт одной транзакцией, и исключение из транзакционного бина пометит её rollback-only целиком.
  Планирование ресинк не трогает — с одним исключением: у CRON-строки в состоянии `PENDING` и не на
  паузе, чьё выражение в декларации изменилось, `next_run_at` пересчитывается. Висящий дедлайн
  посчитан по выражению, которого больше нет, и без пересчёта строка отработала бы по нему ещё раз —
  для задачи, только что получившей окно разброса, это вся установка, просыпающаяся вместе в
  последний раз.
- `ConnectorBootstrap` (ApplicationReadyEvent) — upsert каталога `connectors` из registry
  (код — источник истины для name/description/traits/credential_fields), плюс upsert строк без
  handler'а (`app`, `claude-code`). Задачи на старте не регистрируются:
  декларативные заводятся по `ConnectorCreatedEvent`, динамические — агентом через тулы.
