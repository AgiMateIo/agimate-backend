# control-api

Control API for connector registration, tool delivery, trigger submission, and AI agent integration.

## Configuration

| Setting         | Value        |
|-----------------|--------------|
| Port            | 8080         |
| Context Path    | `/control`    |
| Management Port | 8088         |
| Database        | am_control_db |

## Authentication

| Mechanism | Header | Scope |
|-----------|--------|-------|
| **Connector Auth** | `X-App-Auth-Key: <key>` | `/app/**` — connected-app endpoints |
| **API Key** | `X-Api-Key: <key>` | `/agent/**` — agent API endpoints |
| **JWT** | `Authorization: Bearer <jwt>` | `/manage/**` — management endpoints (`/manage/admin/**` — ADMIN only, see [Админский раздел](#админский-раздел-manageadmin)) |
| **Public** | — | `/`, `/webhook/**`, `/oauth/**`, `/.well-known/**`, `/files/**` (HMAC в query), `/docs/**`, `/actuator/health/**`, `/error`, `/favicon.ico`, `/public/catalog/**` — каталог пресетов агентов и навыков для сайта, только описания ([decisions/public-catalog.md](../decisions/public-catalog.md)), `/public/plans/**` — тарифные планы для страницы цен, лимиты и потолки без цен ([decisions/plan-gift.md](../decisions/plan-gift.md)) |

Цепочки матчатся по порядку: `@Order(1)` JWT (`/manage/**`, `/admin/**`), `@Order(2)` app key,
`@Order(3)` agent key (`/agent/**`, `/acp`, `/mcp`), `@Order(4)` public — и замыкающий
`anyRequest().authenticated()`. Новый путь попадает в первую подходящую цепочку, поэтому контроллер
`/manage/**` обязан быть в `SecurityConfig.JWT_CHAIN_PATHS` (полноту сторожит `ManagePathsSecurityTest`).

## Environment Variables

| Variable                | Description                       |
|-------------------------|-----------------------------------|
| `JWT_PUBLICKEY`         | ECDSA public key (Base64, X.509)  |
| `CENTRIFUGO_APIKEY`     | Centrifugo HTTP API key           |
| `CENTRIFUGO_PRIVATEKEY` | Centrifugo JWT private key        |
| `CENTRIFUGO_PUBLICKEY`  | Centrifugo JWT public key         |
| `APP_CONTENT_LANGUAGE`  | Default content language of the installation: `ru` (default) or `en` — when the client sends no `Accept-Language`, and for the stored connector rows. See [architecture/content-language.md](../architecture/content-language.md) |
| `APP_SECRETS_ENCRYPTION_KEY` | KEK for the envelope-encrypted `secrets` store (AES-256, Base64, 32 bytes). Required outside `local`/`test` profiles — startup fails without it |
| `APP_INTEGRATION_WEBHOOK_BASE_URL` | Public URL for webhook callbacks |
| `APP_MCP_SERVER_PUBLIC_URL` | Public base of the MCP server as its clients see it: `https://mcp.agimate.io` on prod, where the whole host is proxied to control-api under `/control`; locally the default `http://localhost:8080/control`. The OAuth issuer, the resource `<base>/mcp` and the metadata addresses are derived from it, never from `Host`. See [decisions/mcp-server-oauth.md](../decisions/mcp-server-oauth.md) |
| `APP_CONNECTORS_MCP_OAUTH_CLIENT_ID` | HTTPS address of the CIMD document. Empty disables only CIMD; DCR-only servers still connect when DCR is enabled. See [decisions/mcp-oauth-dcr.md](../decisions/mcp-oauth-dcr.md) |
| `APP_CONNECTORS_MCP_OAUTH_REDIRECT_URI` | Frontend callback for MCP OAuth, e.g. `https://agimate.io/connections/oauth/callback`; the same value is registered with DCR. Required for both CIMD and DCR |
| `APP_CONNECTORS_MCP_OAUTH_DCR_ENABLED` | Allow new dynamic client registrations (default `true`). Existing DCR grants keep refreshing with `false`; a re-authorisation that needs a new client is refused |
| `APP_CONNECTORS_MCP_OAUTH_REGISTRATIONS_PER_USER_PER_HOUR` / `..._PER_SERVER_PER_HOUR` | New DCR registrations per user and per authorisation-server origin, per node (default `10` and `100`, `<=0` disables). See [decisions/mcp-oauth-dcr.md](../decisions/mcp-oauth-dcr.md) |
| `INBOUND_RATE_LIMIT_ENABLED` | Inbound rate limiting for app/webhook traffic (default `true`) |
| `INBOUND_RATE_LIMIT_TRIGGERS_PER_MINUTE` | Trigger events per minute per connection — `/app/trigger/new` + `/webhook/*` (default `120`, `<=0` disables) |
| `INBOUND_RATE_LIMIT_TOOL_RESULTS_PER_MINUTE` | Tool results per minute per connection — `/app/tools/result` (default `120`, `<=0` disables) |
| `INBOUND_RATE_LIMIT_FILE_UPLOADS_PER_MINUTE` | File uploads per minute — `/app/files` per connection, `/manage/files` per user (default `30`, `<=0` disables) |
| `INBOUND_RATE_LIMIT_MCP_CALLS_PER_MINUTE` | MCP tool calls per minute per agent — `/mcp` (default `120`, `<=0` disables) |
| `INBOUND_RATE_LIMIT_MCP_TASK_POLLS_PER_MINUTE` | MCP task polls per minute per agent — `tasks/get` and friends (default `240`, `<=0` disables) |
| `INBOUND_RATE_LIMIT_OAUTH_TOKEN_REQUESTS_PER_MINUTE` | `/oauth/token` and `/oauth/revoke` per minute per presented code or token — not per `client_id`, which every user of a CIMD client shares (default `10`, `<=0` disables) |
| `INBOUND_RATE_LIMIT_MCP_CONSENT_REQUESTS_PER_MINUTE` | Consent page calls per minute per user — `/manage/mcp-oauth/authorize/*`, each may fetch a client metadata document (default `30`, `<=0` disables) |
| `INBOUND_RATE_LIMIT_VIEW_CALLS_PER_MINUTE` | Tool calls from connector views per minute per agent — `/manage/agents/{agentId}/views/tools/call` (default `120`, `<=0` disables) |
| `APP_FILES_USER_TTL` | Lifetime of a file the user uploaded themselves (default `90d`); connector-produced files use `APP_FILES_DEFAULT_TTL` |
| `APP_FILES_BACKEND` | Connector file layer blob store: `local` (disk, default; root — `APP_FILES_LOCAL_DIR`, empty = `~/.agimate/files`) or `s3` (`docs/connectors/files.md`) |
| `APP_FILES_BUCKET` / `APP_FILES_ENDPOINT` / `APP_FILES_REGION` / `APP_FILES_ACCESS_KEY` / `APP_FILES_SECRET_KEY` | s3 backend only; empty endpoint = AWS, empty keys = AWS credentials chain |
| `APP_FILES_PRESIGN` / `APP_FILES_PUBLIC_ENDPOINT` | s3 backend only: presigned links straight into the bucket (default off) and the endpoint they point at |

## Inbound Rate Limiting

Trigger and tool-result ingestion from external sources is rate-limited per connection (token bucket, in-memory, burst = the per-minute limit). The key is `connectionId` — for connected apps `app.id == connection.id`, for webhooks it is the path parameter, so all inbound surfaces share one mechanism:

- `/app/trigger/new`, `/app/tools/result` — over-limit requests get **429** `{ "error": { "message": "..." } }`; the app should back off.
- `/webhook/{connectionId}` — over-limit requests are dropped silently with **200** `ok` (the source is unauthenticated, and webhook platforms endlessly retry non-2xx responses). The drop is logged.

## API reference

Paths, request and response schemas are generated from the code. See Swagger at
**`/control/docs/ui`** (profiles `local,develop`; `develop` включается поверх `local`) — the auth
contour for each prefix is in the [Authentication](#authentication) table above.

Common error envelope for every group:

| Status | Meaning |
|--------|---------|
| 401 | Missing or invalid credential |
| 403 | Authenticated but not authorized |
| 429 | Inbound rate limit exceeded (see above) |

### Семантика PATCH

Единственное, чего не видно в сгенерированной схеме: чем «поле не прислали» отличается от «поле
очистили». В OpenAPI оба выглядят как необязательный nullable-параметр, поэтому договорённость
описана здесь и одинакова для всех `PATCH` в `/manage`:

| В теле | Что происходит |
|---|---|
| ключа нет либо `null` | поле не трогаем |
| непустое значение | записываем |
| пустая строка | **очищаем** (пишем `NULL`) |

Пустая строка выбрана вместо трёхсостоянийной обёртки (`JsonNullable`, `Optional`) по двум причинам.
Техническая: MVC у Spring Boot 4 работает на Jackson 3 (`tools.jackson`), а `jackson-databind-nullable`
— модуль Jackson 2, зарегистрировать его на бине `ObjectMapper` нельзя; голый `Optional` трёх
состояний не даёт вовсе — Jackson отдаёт `Optional.empty()` и на отсутствие ключа, и на явный
`null`. Содержательная: очищаемых полей во всём `/manage` четыре, все строковые, и для каждого
«пусто» и «нет значения» — одно и то же.
Собственная обёртка стоила бы десериализатора, `ValueExtractor` для Bean Validation и
`ModelConverter` для springdoc ради различия, которого у этих полей нет.

Поля, которые нельзя очистить (`name` у агента и команды), на пустую строку отвечают `400`.

Отдельно у `PATCH /manage/agents/{id}`: смена `type` с `WEBHOOK` на любой другой **сама** зануляет
`webhookUrl` и удаляет секрет `webhookAuthHeader` — иначе у агента остаются адрес и ключ, которые
уже никто не прочитает, а помнить об этом пришлось бы каждому клиенту. Обратный переход требует
`webhookUrl` — либо в теле запроса, либо уже сохранённого.

`PUT /manage/apps/{appId}` частичный с самого начала, поэтому `PATCH /manage/apps/{appId}` делает
ровно то же самое и добавлен только ради канонического глагола. Двух поведений здесь нет — второй
метод делегирует первому.

## Каталог пресетов подключений

`GET /manage/connector-presets/` и `/{code}` — карточка, предзаполнение формы и `connection.identity`
для каталога коннекторов. Параметры списка: `search`, `connectorCode`, `category`, `jurisdiction`.
`GET /public/catalog/connector-presets/` и `/{code}` — тот же каталог без авторизации, но только
карточка и `availability`: форма и `identity` наружу не отдаются. Публичный ответ кэшируется
(`Cache-Control: public, max-age=300`, `Vary: Accept-Language`).

Создание подключения не меняется: `POST /manage/connections/` принимает обычные `credentials`, а
`presetCode` не передаётся. Пресет — источник значений формы; фронт подставляет их в стандартную
форму, дальше работает живой `validateCredentials`. Подробности —
[../decisions/connector-presets.md](../decisions/connector-presets.md).

## Пуш-уведомления

Устройств, токенов и транспорта здесь нет: control-api собирает **содержание** уведомления и отдаёт
его user-api, который владеет устройствами
([decisions/push-notifications.md](../decisions/push-notifications.md)).

Ответ агента (`direction=AGENT`, поток не `progress`) поднимает событие в `WebchatMessagePublisher`,
`WebchatNotificationListener` ловит его **после коммита** и **вне потока доставки**
(`notificationExecutor`, виртуальные нити) и зовёт `POST /internal/notifications` у user-api с общим
секретом в заголовке `X-S2S-Key`. Payload — только `data`: `type`
(`webchat_message`), `sessionId`, `agentId`, `agentName`,
`messageId`, `preview` (выключается `app.notifications.preview`).

Вызов «выстрелил и забыл»: доставка уведомления и так best-effort, а потерянное чинится следующим
сообщением. Пустой `app.user-api.url` — уведомления не уходят вовсе.

Чего сервер **не** делает: не молчит, когда открыт тот же чат (это знает только клиент), не
дедуплицирует (клиент — по `messageId`) и не считает бейдж.

## Каталог LLM-провайдеров

`GET /manage/llm-providers/catalog/` отдаёт известные шлюзы, которыми фронт предзаполняет форму
добавления провайдера: `base_url`, диалект генерации картинок (`media_transport`), модели на старт,
`extra_body` уровня провайдера и ссылку, где взять ключ. Пользователь дописывает только имя и
API-ключ.

`extra_body` в каталоге — маршрутизация шлюза, о которой пользователь не догадается спросить: у
OpenRouter это `provider.require_parameters` (не отдавать запрос хостеру, который молча выбросит
`tools`, `max_tokens` или `reasoning`) и мягкий порог скорости `preferred_min_throughput`. Как и модели,
это только предзаполнение: правка сида не доезжает до уже созданных провайдеров.

Каталог существует ради двух полей, которых пользователь знать не может: точной формы `base_url`
(`https://openrouter.ai/api/v1` — с `/v1`, без хвостового слэша) и транспорта медиа, который у
двух `OPENAI_COMPATIBLE`-шлюзов разный. **В резолве он не участвует никогда** — заполняет форму и
на этом заканчивается, источник истины для работающего провайдера остаётся строкой `llm_providers`.
Этим он отличается от таблицы префиксов `base_url`, отложенной в
[decisions/media-transport.md](../decisions/media-transport.md): без сопоставления по URL нет ни
нормализации, ни молчаливых промахов, а ошибка ловится, пока форма ещё открыта.

Записи сидятся из `resources/seed/llm-providers.yaml` при каждом старте, upsert по `code`.
Владение разделено:

| Что | Кто владеет | Следствие |
|---|---|---|
| Содержимое (`base_url`, модели, транспорт, тексты) | сид | протухший id модели чинится деплоем, а не миграцией данных |
| `enabled` | инсталляция | отключённая рекомендация остаётся отключённой после апгрейда |
| Строка с кодом вне сида | инсталляция | обход идёт по файлу, а не по таблице — корпоративный шлюз не трогают |

Правка остальных полей руками в БД будет затёрта следующим стартом: таблица здесь переключатель,
а не редактор.

В каталоге только то, что работает целиком: агентский цикл говорит на OpenAI-диалекте
(`ModelFactory` в agent-worker), поэтому `ANTHROPIC` и `GEMINI` — которые дискавери поддерживает —
обещали бы агента, который не запустится. Проверяется тестом `LlmCatalogSeedTest`.

Описания переводятся через `seed/texts/<lang>/llm-providers.properties` (ключ `<code>.description`);
названия — бренды и не переводятся. Английский текст в YAML — первоисточник и фолбэк, поэтому
файла для `en` нет, как и у коннекторов.

### Снапшот возможностей моделей

`llm_model_defaults` — курируемый фолбэк для провайдеров, чей `/models` отдаёт голые id без
метаданных (OpenAI, Anthropic). Накладывается по полям в `refresh-models`, значение из дискавери
всегда бьёт снапшот, отсутствие строки означает «неизвестно» — ровно как до появления таблицы.
В снапшоте есть и прямые id DeepSeek (`deepseek-flash`, `deepseek-v4-pro`): его `/models` отдаёт
окно, потолок вывода и модальности, но не `supported_parameters`, а без него `registryDefaults` не
шлёт `max_tokens`. Дискавери читает обе формы листинга — OpenRouter (`context_length`,
`architecture.*`, `top_provider.max_completion_tokens`) и DeepSeek (`context_window`,
`max_output_tokens` и корневые модальности).

Снапшот живёт в `resources/seed/llm-models.yaml` и сидится тем же способом, что и каталог:
`LlmModelDefaultsBootstrap` делает upsert по `model` на каждом старте, записи вне файла не трогает,
а совпавшие не переписывает — иначе несколько сотен UPDATE'ов на каждый старт обнулили бы смысл
`updated_at`. Миграция таблицу только создаёт и не наполняет: INSERT-блок в changelog'е застывал бы
на том, чем инсталляцию засеяли впервые, и сдвинуть его могла бы только миграция данных.
Перезапись безопасна — в таблицу никто не пишет в рантайме, а фолбэк применяется по полям.

Цены — часть той же строки: `input_points_per_mtok`, `output_points_per_mtok`,
`cache_read_points_per_mtok`, `cache_write_points_per_mtok` и `call_points` в очках (за миллион
токенов, у `call_points` — за вызов), плюс `price_origin`. Дискавери в `refreshModels` пишет цены из
`raw_metadata.pricing` и помечает строку `PROVIDER`, ручные (`MANUAL`) не перезаписывает. Снапшот
несёт цены листинга OpenRouter (USD за миллион токенов, сид переводит их в очки): это `SEED`,
перезаписывается на каждом старте, пока цену не задали руками. Цен за изображение и звук, поиска и
internal-reasoning, часового кэша и тарифных ступеней по контексту в схеме строки нет — применяется
базовая ставка. Цены за вызов в листинге нет, поэтому `call_points` из сида не заполняется и
медиа-модели оцениваются по токенам.

Файл снапшота зеркалит живой листинг OpenRouter: модель, которой там больше нет, из файла
удаляется. Уже засеянную строку это не удаляет — upsert только добавляет и обновляет, — но новые
установки такую модель не узнают. Плавающие алиасы `~vendor/model-latest` и варианты `:batch` в
снапшот не попадают.

Строку можно править из админки (`/manage/admin/llm/default-models`; схемы запросов и ответов — в
Swagger): правка помечает её `manual`, и сид такую строку пропускает целиком — и возможности, и
цены, — пока её не сбросят к снапшоту. Правка возможностей доезжает до провайдерской строки при
следующем `refresh-models` (фолбэк накладывается только на пустые поля), цена читается прайсером
сразу.

### Цепочка привязок на назначение

`agent_llms` — не одна строка на `(агент, назначение)`, а упорядоченная цепочка: unique
`(agent_id, purpose, priority)`, до пяти привязок на назначение
([решение](../decisions/agent-llm-purpose-chain.md)). `LlmCredentialsResolver.resolveFor` берёт
первую **пригодную** привязку: провайдер включён, модель не `UNAVAILABLE`, модель умеет
модальность назначения (`image` в `output_modalities` для `IMAGE`, в
`input_modalities` для `VISION`; пустой список — «не объявлено», проверка пропускается). Ошибка
самого вызова следующую привязку не пробует: запрос мог быть уже оплачен. У PLATFORM-агента до
перебора цепочки проверяются лимит и потолки тарифного плана пользователя — один раз, потому что
платформа платит за всю цепочку; BYOK-агент их не проверяет
([usage-plans.md](../decisions/usage-plans.md)).

Источник моделей агента (`agents.llm_source`) решает, какая цепочка работает
([решение](../decisions/platform-llm-purposes-and-agent-source.md)): `PLATFORM` читает только
`platform_llms` — глобальные цепочки платформы на каждое назначение, — а собственные привязки
агента остаются в базе неактивными; `BYOK` читает только собственные привязки и списки назначения
своих chat-провайдеров. Цепочки не смешиваются: PLATFORM-агент не тратит пользовательские ключи,
BYOK-агент — платформенные.

| Источник | Назначение | Порядок |
|---|---|---|
| `PLATFORM` | `CHAT` | `platform_llms[CHAT]` |
| `PLATFORM` | `IMAGE`, `VISION`, `AUDIO_*` | `platform_llms[purpose]` |
| `PLATFORM` | `ROUTINE` | `platform_llms[ROUTINE]` → `platform_llms[CHAT]` |
| `BYOK` | `CHAT` | привязки `CHAT` по `priority`; без привязок — понятный отказ, платформа не подставляется |
| `BYOK` | `IMAGE`, `VISION`, `AUDIO_*` | привязки назначения → списки назначения chat-провайдеров агента |
| `BYOK` | `ROUTINE` | привязки `ROUTINE` → списки `ROUTINE` chat-провайдеров → модель `CHAT` агента |

Явные привязки — закрытое множество: платформа не подставляется, даже когда непригодны все, иначе
исчерпанный лимит пользователя молча тратил бы деньги платформы. `[]` в `purpose_priority`
выключает назначение у этого провайдера и не останавливает цепочку. У платформенных назначений
`[]` больше не существует: выключенное назначение — отсутствие строк в `platform_llms`, а у
платформенного провайдера поле `purpose_priority` не читается и не отдаётся.

Платформенные назначения настраивает только админ: `GET /manage/admin/llm/purposes/`,
`PUT/DELETE /manage/admin/llm/purposes/{purpose}`. Платформенным провайдером считается любая
строка `llm_providers` с владельцем `SYSTEM_USER_ID`; их может быть несколько, у каждого свой ключ
и адрес. Удаление такого провайдера запрещено, пока на него ссылается `platform_llms`
(`ON DELETE RESTRICT`, сервис отвечает 400).

Тип отказа выбирается по общей причине, а не по последней попытке (от него зависит gRPC-статус):
все выключены — `LlmProviderDisabledException`, остальное — `NoCapableModelException` у медиа
(текст видит агент, у BYOK он дополнен предложением переключить агента на платформу) и
`NotFoundStatusException` у `CHAT`/`ROUTINE` (воркер подменяет текст своим шаблоном, причины уходят
в лог). Исчерпанный план отказывает раньше, до разбора цепочки.

API: `GET /manage/agents/{agentId}/llms/` — плоский список с `priority`, `source` и `active`;
`POST /` добавляет в конец (`max + 1`); `PUT /{purpose}` заменяет цепочку списком `bindings`
(`[]` равносилен `DELETE`, на пустом назначении создаёт цепочку); `DELETE /{purpose}` снимает
назначение. Дубли `(провайдер, модель)` и цепочки длиннее пяти отклоняются. Для PLATFORM-агента
листинг показывает эффективную платформенную конфигурацию (`GENERIC` — все назначения, внешние —
только медиа) и собственные строки с `active = false`; добавление и замена в manage API отвечают
400, удаление и `PUT []` разрешены как уборка. Режим меняет
`PUT /manage/agents/{agentId}/llm-source` с телом `{source}`. `GET /agent/llm/` и
`GET /agent/llm/{purpose}` отдают только активные BYOK-привязки; у PLATFORM-агента это пустой
список и 404 — платформенная конфигурация наружу не выходит.

### Слои `extra_body`

Тело запроса к `/chat/completions` собирает `LlmCredentialsResolver` из трёх слоёв, каждый
следующий бьёт предыдущий (`ExtraBodyMerge`: объекты сливаются рекурсивно, скаляры и массивы
заменяются, `null` удаляет ключ — как в JSON Merge Patch):

```
дефолты реестра  <  extra_body провайдера  <  extra_body модели
```

Дефолт реестра сейчас один — лимит вывода. Без него хостер подставляет своё умолчание, и
reasoning-модель на маленьком умолчании тратит его целиком на рассуждения и заканчивает `length`,
не написав ответа. Значение — `min(max_output_tokens, 32768, context_window / 2)`: реестр хранит
лимит лучшего хостера листинга (бывает и сотни тысяч), а хостер, сверяющий `prompt + max_tokens`
с окном, отказывает всему запросу, — половина окна оставлена под промпт, размер которого здесь
неизвестен. Ключ выбирается по `supported_parameters` (`max_tokens`, иначе `max_completion_tokens` —
reasoning-модели OpenAI отвергают первый); без строки реестра, лимита или списка параметров не
шлётся ничего. Нужен ответ длиннее — `max_tokens` в `extra_body`, убрать дефолт — `"max_tokens": null`.

Дефолты получают только те, чьё тело уходит в `/chat/completions`: цикл агента (`CHAT`) и рутина
(`ROUTINE`, компакция). Медиа-назначения — нет: их тело может уйти в эндпойнт картинок или звука,
который лишнее поле отвергнет.

## Учёт потребления

Единица — **очко**, сотая доля доллара США. Хранится с точностью `10^-6` (`NUMERIC(20,6)`),
округляется один раз на вызов. Ставки задаются в очках за миллион токенов (или за вызов у медиа),
то есть в форме «доллары за миллион × 100».

Источник правды — журнал `usage_log`: одна строка на вызов с ценой (`points`), режимом
(`pricing_mode`: `REPORTED`, `ESTIMATE`, `ESTIMATE_FALLBACK`, `FREE`), суммой и курсом провайдера
(`cost_rub`, `rub_per_usd`), явными полями ресурса и плательщиком (`payer`: `PLATFORM` или `USER`,
его выводит `UsageMeter` по владельцу провайдера). Текущее состояние окна — две таблицы: строки
баланса `usage_balances` (одна на разрез и окно: очки, токены, вызовы) и якорь окна
`usage_windows`. Обе таблицы обновляются в той же транзакции и от той же метки времени, что и
строка журнала. Ключ `call_id` даёт идемпотентность: `tool:<toolCallLogId>` у инструмента и
медиа-вызова внутри тула, `media:<uuid>` — запасной ключ прямого вызова сервиса. Повторный отчёт
журнал не пишет и балансы не трогает.

Субъект учёта один — пользователь. Агент, модель и подключение — разрезы журнала и баланса, а не
субъекты лимита.

### Окна и суммы

Окна привязаны к первому списанию: якорь хранится в `usage_windows`, окно — это
`[якорь, якорь + длительность)`; `FIVE_HOURS` — 5 часов, `WEEK` — 7 суток. Истёкшее или
отсутствующее окно даёт ноль и не показывает момент сброса в прошлом. Сумма окна — сумма строк
`usage_balances` этого окна, журнал проверка не читает. Один и тот же расчёт используют вьюха
провайдеров и обзор плана; календарных окон нет. Сброс залповый: по истечении весь лимит
возвращается сразу, а следующее списание открывает новое окно.

### Лимиты

Лимит у пользователя один — тарифный план ([usage-plans.md](../decisions/usage-plans.md)): общий
лимит окна и, по желанию, потолки назначений и инструментов. Проверка — `PlanQuotaEnforcer` до
вызова: сначала общий лимит, затем потолки вызова; у PLATFORM-агента она идёт один раз на цепочку,
BYOK не проверяется. Потолок инструмента проверяется в `ToolUsageGate` перед вызовом, списание идёт
после успеха. Лимит мягкий: перерасход не больше одного вызова, при параллельных вызовах — не
больше числа вызовов в полёте.

Квот провайдеров больше нет: таблица `usage_quotas` удалена миграцией `12/09-01`, админский API и
`UsageQuotaEnforcer` удалены. Экран провайдеров показывает расход, но не остаток квоты.

### API

| Метод | Что |
|---|---|
| `GET /manage/llm-usage/` | расход по провайдерам: по строке на провайдера, оба окна с якорем, моментом сброса, `points`, `tokens`, `requests` |
| `GET /manage/usage-plan/` | обзор своего плана: оба окна с лимитом, платформенным расходом, остатком и процентом от лимита, разбивкой по назначениям, инструментам и потолкам групп |
| `GET /manage/admin/usage-plan/{userId}/` | тот же обзор для произвольного пользователя |
| `GET /manage/admin/usage-log/` | страница журнала: строки `usage_log` с фильтрами `payer` (по умолчанию `PLATFORM`), `userId`, `agentId`, `from`/`to` (момент `from` включается, `to` — нет); сортировка по `createdAt`, `points` или счётчикам токенов |
| `GET/POST /manage/admin/usage-plans/` | список планов (оба лимита, потолки, `system`, число явных назначений) и создание плана |
| `PATCH/DELETE /manage/admin/usage-plans/{planId}` | изменить имя, лимиты и набор потолков целиком; удалить план, если он не системный и не назначен |
| `PUT/DELETE /manage/admin/usage-plans/assignments/{userId}` | назначить план из тела `{ "planId": … }` либо вернуть пользователя на `free` |
| `GET /manage/admin/usage-plans/analytics/?from=&to=` | использование каждого плана за период: активные и назначенные пользователи, платформенные и BYOK-очки, распределение по пользователям, состав по назначениям и инструментам |
| `GET /manage/admin/usage-plans/{planId}/pressure/?from=&to=` | давление лимита: пики 5 часов и недели по каждому активному пользователю плана, доля упёршихся в текущие лимиты, список пользователей для симуляции |
| `GET /manage/usage-breakdown/?groupBy=AGENT\|MODEL\|CONNECTION&from=` | разрезы своего журнала: строки `{key, points, tokens, calls}`; `from` по умолчанию 30 суток назад |
| `GET /manage/admin/llm-usage/{userId}/` | то же, что пользовательская вьюха, для произвольного пользователя (только админ) |

`AGENT` суммирует LLM и TOOL вместе, `MODEL` — только LLM-строки, `CONNECTION` — только TOOL-строки
с подключением. `/manage/llm-usage/` отдаёт расход по провайдерам; лимиты и потолки пользователя
видны в обзоре плана.

В аналитике и давлении расход относится к плану, на котором пользователь состоит сейчас, поэтому
смена плана переносит на него всю историю. Пики скользящие и считаются по часовым бакетам, а не по
якорным окнам. BYOK показан отдельно и в расход плана не входит.

Период у обеих ручек полуоткрытый и в UTC: незаданный `to` — это «сейчас», незаданный `from` — на
30 суток раньше `to`; длина ограничена 366 сутками у аналитики и 92 у давления, `from >= to` и
слишком длинный период дают 400, неизвестный план у давления — 404.

### Тарифные планы

План задаёт пользователю два независимых лимита — `FIVE_HOURS` и `WEEK` — и, по желанию, потолки
разрезов: назначение (`CHAT`, `IMAGE`, …), инструмент или группу целиком (`LLM`/`TOOL`). Лимиты и
потолки редактируются набором целиком: тело несёт оба окна и список потолков, отсутствующие
потолки удаляются. Пользователь без назначения — на системном `free`; `free` удалить нельзя, а
назначенный план удаляется только после снятия назначений (409). Схемы запросов и ответов —
в Swagger.

Обзор плана (`GET /manage/usage-plan/` и админский `GET /manage/admin/usage-plan/{userId}/`) отдаёт
план и оба окна в порядке `FIVE_HOURS`, `WEEK`. В окне: начало окна, лимит, платформенный расход,
остаток, процент от лимита и три массива — `groups`, `purposes`, `tools`. Строка назначения или
инструмента несёт очки, процент от лимита, процент от расхода окна, число вызовов и — если у
разреза есть свой потолок — его размер и процент от потолка (`null`, когда потолка нет).
`percentOfSpend` считается от всех трат окна, поэтому сумма по назначениям и инструментам равна
100% — до округления каждой строки до двух знаков (возможны 99,99 или 100,01).

`groups` — потолки, которые относятся к ресурсу целиком (`LLM` или `TOOL`), с суммой строк,
которые потолок покрывает. Строка группы есть **даже при нулевом расходе**: это объявление
потолка, а не отчёт о тратах. `purposes` и `tools`, наоборот, содержат только строки с ненулевым
расходом; пустые массивы легальны. BYOK в обзор не входит: план считает только
`payer = 'PLATFORM'`.

### Инструменты

Кто платит за вызов, решает таблица цен `tool_tariffs`: строка `(connector_code, tool_name)` с
`points_per_call` — платформа списывает эту цену, строки нет — вызов бесплатен. Коннектор ничего не
объявляет. `ToolUsageGate` перед вызовом спрашивает цену и, если она есть и не ноль, проверяет
потолки плана для этого инструмента; после успеха списывает. `web_search` — единственный
тарифицированный тул (одно очко из `seed/tool-tariffs.yaml`), медиа-тулы не тарифицируются: их
расход списывает LLM-путь. Лимит поиска — не счётчик, а потолок плана: системный `free` уже несёт
групповой `TOOL` 2/40. Администратор правит потолок `TOOL` или `web_search` в плане
(`/manage/admin/usage-plans/`), например 10 очков. Если план не объявляет ни одного из них, поиск
ограничен только общим лимитом окна. Цены правятся в `/manage/admin/tools/tariffs/` (строки таблицы
цен). Каталог коннекторов и их тулов для экрана — прежние `GET /manage/connectors/` и
`GET /manage/connectors/{code}/tools/`.

### Настройки

| Свойство | По умолчанию | Что это |
|---|---|---|
| `app.usage.rub-per-usd` | 100 | курс перевода суммы провайдера в очки |
| `app.usage.input-points-per-mtok` | 1000 | запасная ставка входных токенов |
| `app.usage.output-points-per-mtok` | 4000 | запасная ставка выходных токенов |
| `app.usage.cache-read-points-per-mtok` | 100 | запасная ставка чтения кэша |
| `app.usage.cache-write-points-per-mtok` | 1000 | запасная ставка записи кэша |

Снаружи свойства видны как `APP_USAGE_*` по обычному маппингу Spring Boot. Запасные ставки
применяются по полям: к тем статьям, которых нет ни у провайдера, ни в `llm_model_defaults`; такая
строка получает `ESTIMATE_FALLBACK`.

### Обслуживание

Часовая `UsageReconciliationTask` делает две вещи, каждая в своём try/catch: досписывает
завершённые платные вызовы инструментов без строки журнала (`occurred_at = finish_at`, окно
24 часа, до 500 строк) и сверяет строки баланса, изменённые за сутки, с суммой журнала от якоря
окна. Расхождение только логируется — баланс не перезаписывается.

## Админский раздел `/manage/admin`

Всё под этим префиксом требует роль `ADMIN`; префикс — единственный гейт. Он же целиком (а не
поимённо, как остальные manage-контроллеры) добавлен в `securityMatcher` JWT-цепочки, поэтому новый
админский эндпойнт не требует правки `SecurityConfig` — и не может уехать в прод без роли.
Обратная сторона: контроллер, повешенный на путь вне префикса, теряет гейт молча, поэтому
принадлежность пакета и пути сверяет `ManageAdminSectionTest`. `@PreAuthorize` в контроллерах
раздела намеренно нет — иначе гейт был бы в двух местах, и не было бы видно, какое из них главное.

В разделе шесть ресурсов. Платформенные назначения — `GET /manage/admin/llm/purposes/` и
`PUT/DELETE /manage/admin/llm/purposes/{purpose}` (форма — в «Цепочка привязок на назначение»).
Тарифные планы и назначения — `/manage/admin/usage-plans/` (форма — в «Тарифные планы»). Выдача
сброса — `POST /manage/admin/usage-resets/` (покупка, поддержка, администратор). Журнал трат —
`GET /manage/admin/usage-log/` (форма строки — в таблице API учёта). Расход
произвольного пользователя — `GET /manage/admin/llm-usage/{userId}/`: форма ответа та же, что у
пользовательского `/manage/llm-usage/`, — по провайдеру на строку, оба окна с якорем и моментом
сброса, очками, токенами и числом вызовов. Неизвестный `userId` — не ошибка: справочником
пользователей владеет user-api, а control-api видит только `user_id` в своих балансах, поэтому
ответ — включённые платформенные провайдеры с нулями (их может не быть). Обзор плана
`GET /manage/admin/usage-plan/{userId}/` у неизвестного пользователя отдаёт `free` с нулевым
расходом.

Истории по календарным периодам во вьюхах нет: вьюха отдаёт текущие окна, а разрезы журнала
(`/manage/usage-breakdown/`) принимают только `from` — от указанной даты и до «сейчас». Деньги в вьюхе есть, в очках, и цена вызова
хранится в журнале на момент списания, поэтому смена прайса не переписывает прошлое.

Смена роли пользователя живёт в user-api ([user-api.md](user-api.md)) — там же и оговорка про
задержку: control-api берёт роль из claim'а access-токена, поэтому понижение доходит до него
только со следующим refresh.

## Tool invocation

A tool call never executes inside the request that asked for it — the caller gets an id and the
result arrives asynchronously. This is what lets a tool run inside an app on a machine the platform
does not control, and it is why every tool call has a log row:

1. The agent asks control-api to invoke a tool on a connection.
2. control-api authorizes it against ABAC (`ConnectionAccessEvaluator`, `PolicyKind.TOOL`),
   writes a `tool_call_logs` row and returns its id.
3. Execution is dispatched by connector kind — internal connectors run in-process, integrations
   call the platform API, `APP` connectors get a Centrifugo push.
4. The executor reports the result back; the log row is completed and the result is delivered to
   the agent over its channel.

Backend-side jobs follow the same shape through `connector_jobs`, claimed with
`FOR UPDATE SKIP LOCKED` (`docs/architecture/connectors.md`).

## Inbound triggers

Inbound events — an app trigger, a platform webhook, a message in a channel — converge on one
path: `TriggerRouterService` decides **which** agents get the event (bindings plus ABAC with
`PolicyKind.TRIGGER` and an optional `params_filter`), and the channel decides **how** the
conversation is conducted (message extraction, chat filtering, reply). Policy and channel are
deliberately separate layers; see
[channels-and-triggers.md](../architecture/channels-and-triggers.md).

## Database

Migrations: `services/control-api/src/main/resources/db/changelog/`.

| Area | Tables |
|---|---|
| Agents | `agents`, `agent_presets`, `agent_skills`, `agent_skill_connections`, `agent_starters`, `agent_llms`, `agentic_teams`, `skills` |
| Runs | `agent_runs`, `agent_run_turns`, `trigger_logs`, `tool_call_logs`, `webhook_delivery_logs` |
| Connections | `connectors`, `connections`, `connection_tools`, `connection_triggers`, `agent_connections`, `agent_connection_policies`, `connector_jobs`, `mcp_oauth_grants`, `mcp_oauth_tokens` |
| Channels | `channels`, `agent_sessions`, `channel_session_messages`, `webchat_messages` |
| Apps and files | `apps`, `files`, `file_references`, `file_versions`, `secrets` |
| LLM | `llm_providers`, `llm_provider_models`, `llm_model_defaults`, `llm_provider_catalog`, `platform_llms` |
| Usage | `usage_log`, `usage_windows`, `usage_balances`, `usage_resets`, `usage_plans`, `usage_plan_limits`, `user_usage_plans`, `tool_tariffs`; устаревшая `llm_usage_counters` живёт до отдельного релиза после стабильной волны B |
| Connector data | `persistent_memory_hot`, `persistent_memory_cold`, `sheets`, `sheet_rows`, `boards`, `board_tasks`, `board_task_comments` |
