# AgiMate — документация

Платформа, где специализированные ИИ-агенты работают вместе: скиллы описывают, что агент умеет,
коннекторы дают ему тулы, триггеры и фоновые джобы, приложения выносят его за пределы браузера.

Разделы устроены по тому, зачем вы сюда пришли.

## Начать отсюда

| | |
|---|---|
| **[architecture/overview.md](architecture/overview.md)** | Из чего состоит система и почему именно так — читается один раз, целиком |
| **[operations/local-stack.md](operations/local-stack.md)** | Поднять локально за одну команду |
| **[roadmap.md](roadmap.md)** | Что впереди и в каком порядке |
| **[../AGENTS.md](../AGENTS.md)** | Точка входа для ИИ-кодинг-агентов: команды, карта репозитория, правила |

Схемы запросов и ответов здесь не дублируются — они генерируются из кода. Поднимите локальный
стенд (см. [operations/local-stack.md](operations/local-stack.md)), затем запустите сервис с
профилями `local,develop` и откройте OpenAPI:

```bash
SPRING_PROFILES_ACTIVE=local,develop ./gradlew :control-api:bootRun
# → http://localhost:8180/control/docs/ui — порт из application-local.yaml
```

`develop` включается поверх `local`, а не вместо него: `local` даёт ключи, без которых сервис не
стартует, а `develop` включает springdoc.

## Архитектура

Как устроено и почему. Читается для понимания системы, а не для решения конкретной задачи.

| | |
|---|---|
| [overview.md](architecture/overview.md) | Сервисы, владение данными, аутентификация, порты |
| [agents-and-runs.md](architecture/agents-and-runs.md) | Сборка контекста агента: три корзины, `ContextSpec`, рендерер в воркере |
| [connectors.md](architecture/connectors.md) | SPI коннекторов: капабилити, реестр, джобы |
| [channels-and-triggers.md](architecture/channels-and-triggers.md) | Маршрутизация триггеров и каналы: политика решает «кому», канал — «как» |
| [content-language.md](architecture/content-language.md) | Язык системного контента установки |
| [outbound-http.md](architecture/outbound-http.md) | Исходящие вызовы по пользовательскому адресу: где они, и чем закрыты |

## Контракты

Интерфейсы, которых нет в OpenAPI: другой транспорт или другая сторона.

| | |
|---|---|
| [worker-protocol.md](contracts/worker-protocol.md) | control-api ↔ agent-worker: DBOS + gRPC |
| [acp.md](contracts/acp.md) | Agent Client Protocol поверх WebSocket, для IDE |
| [mcp-server.md](contracts/mcp-server.md) | MCP-сервер: тулы и навыки агента наружу, ревизия 2026-07-28 |
| [api-keys.md](contracts/api-keys.md) | Позиционный формат ключей платформы |
| [centrifugo-channels.md](contracts/centrifugo-channels.md) | Неймспейсы реального времени и выпуск токенов |
| [trigger-log-probe.md](contracts/trigger-log-probe.md) | Probe-код обнаружения каналов: бэкенд, фронт и текст в мессенджере |

## Эксплуатация

| | |
|---|---|
| [local-stack.md](operations/local-stack.md) | Локальный стенд: профили `infra`, `edge`, `full` |
| [deploy.md](operations/deploy.md) | Переменные окружения, генерация ключей, порты |
| [ci.md](operations/ci.md) | Сборка и деплой |
| [agent-worker-load-calculator.html](operations/agent-worker-load-calculator.html) | Ёмкость воркера: сколько ранов одновременно и где узкое место — LLM-слоты, RAM или CPU |

## Разработка

Как менять код: конвенции, проверки, формат коммитов. Точка входа для ИИ-агентов — [../AGENTS.md](../AGENTS.md).

| | |
|---|---|
| [development/code-conventions.md](development/code-conventions.md) | Полный свод: язык, слои, HTTP, данные, коннекторы, тесты, документооборот |
| [../services/AGENTS.md](../services/AGENTS.md) | Сборка и тесты, layout модулей, правила для Java-кода |
| [../CONTRIBUTING.md](../CONTRIBUTING.md) | Настройка, коммиты, pull request'ы |

## Сервисы

| | |
|---|---|
| [control-api.md](services/control-api.md) · [user-api.md](services/user-api.md) · [agent-worker.md](services/agent-worker.md) | Настройки, переменные окружения, устройство |

## Коннекторы

| | |
|---|---|
| [files.md](connectors/files.md) | Файловый слой, ссылки `agf_` |
| [platform.md](connectors/platform.md) | Мета-агент, управляющий платформой |
| [persistent-memory.md](connectors/persistent-memory.md) · [sheets.md](connectors/sheets.md) | Долгая память и таблицы агента |
| [context-loaders.md](connectors/context-loaders.md) | `skill-loader` и `tool-loader`: раскрытие навыков и схем тулов по требованию |
| [subagents.md](connectors/subagents.md) | Субагенты: поручения своим копиям в сессиях канала, отчёт в разговор |
| [sessions.md](connectors/sessions.md) | `sessions`: параллельные разговоры блоком, поиск по сказанному, скрытая компакция окна и заголовок |
| [agents.md](connectors/agents.md) | Агенты команды: поручения другому агенту по схеме субагентов, круг — команда |
| [web.md](connectors/web.md) | `web`: поиск через Yandex Search API и чтение страниц в markdown |
| [time.md](connectors/time.md) | `time`: текущее время, часовой пояс агента и отложенные задачи |
| [webchat.md](connectors/webchat.md) · [media.md](connectors/media.md) · [astro-divination.md](connectors/astro-divination.md) | Остальные коннекторы |

## Решения

Что и почему было решено. Прошлое не протухает — в отличие от планов.

Что означают статусы в шапке и когда такой документ заводится —
[«Как ведётся документация»](#как-ведётся-документация).

| | |
|---|---|
| [uuid-primary-keys.md](decisions/uuid-primary-keys.md) | Переход на UUIDv7 в первичных ключах |
| [schema-conventions.md](decisions/schema-conventions.md) | Имена индексов и ограничений, комментарии в changelog'ах, сворачивание `updates/` в `initial/` |
| [media-transport.md](decisions/media-transport.md) | Как выбирается диалект провайдера при генерации изображений |
| [acp-comparison.md](decisions/acp-comparison.md) | Agent Communication Protocol против нашей архитектуры |
| [mcp-oauth.md](decisions/mcp-oauth.md) | OAuth в MCP-коннекторе: discovery по 401, CIMD с DCR-фолбэком, состояние на коннекции |
| [reasoning-content.md](decisions/reasoning-content.md) | Где живёт рассуждение модели: поле сообщения и `thinking_text`, потому что провайдер требует его назад |
| [run-cancellation.md](decisions/run-cancellation.md) | Остановка рана: кооперативная отмена на шве, drain тул-хода, точка невозврата по `openWorldHint` |
| [history-from-turn-ledger.md](decisions/history-from-turn-ledger.md) | История сессии из журнала ходов `agent_run_turns`, а не из проекции канала |
| [message-stores.md](decisions/message-stores.md) | У каждого канала одно платформенное хранилище сообщений — свой лог плагина или общая проекция; поля-копии без читателей удалены (`message_json`, `completed`) |
| [steering.md](decisions/steering.md) | Сообщение в занятую сессию подхватывает бегущий ран, а не следующий из очереди |
| [detached-tools.md](decisions/detached-tools.md) | Результат долгого тул-вызова приходит триггером, а не держит ход модели |
| [mcp-tasks.md](decisions/mcp-tasks.md) | Долгий вызов по MCP отвечает хэндлом таска; таск — строка `tool_call_logs` |
| [agent-sessions.md](decisions/agent-sessions.md) | Сессия есть у каждого рана и служит ключом упорядочивания, а не артефактом канала |
| [referrals.md](decisions/referrals.md) | Кто кого привёл: `?ref=` через cookie, атрибуция только при создании аккаунта, ссылка доступа не даёт |
| [agent-participants.md](decisions/agent-participants.md) | Разные люди в одном канале: `agent_participants` обязателен у канального рана; личность — тип и ключ, полномочия — сравнение аккаунтов |
| [native-auth.md](decisions/native-auth.md) | Вход нативного клиента: одноразовый код с PKCE вместо cookie, реестр сессий устройств, desktop loopback |
| [push-notifications.md](decisions/push-notifications.md) | Пуш-уведомления: устройства и транспорт у user-api, содержание у control-api, между ними реле |
| [push-second-channel.md](decisions/push-second-channel.md) | Второй канал уведомлений: FCM тем же универсальным API, параллельно RuStore, а не вместо |
| [agent-to-agent-internal.md](decisions/agent-to-agent-internal.md) | Агенты одного пользователя поручают друг другу работу: коннектор `agents` по схеме субагентов, круг — команда, как у доски; привязка — участие, ABAC — исключения |
| [team-membership.md](decisions/team-membership.md) | Назначение агента в команду и исключение из неё: командные подресурсы, `update_agent(teamId)`, командные навыки `agents`/`board` синхронны с членством |
| [agent-requests-view.md](decisions/agent-requests-view.md) | Поручения команды глазами пользователя: единица — ветка адресата, статус считается по её ранам, список и переписка под командой |
| [agent-rooms.md](decisions/agent-rooms.md) | Рой агентов в общем чате: лента комнаты — надсистема, сессия участника — его подробности; будит только адрес, «увидеть» отделено от «проснуться» |
| [subagents.md](decisions/subagents.md) | Агент поручает подзадачу своей копии: ребёнок — сессия канала `subagents`, квитанция сразу, отчёт триггером в разговор, цепочка ранов в `origin_run_id` |
| [email-password-auth.md](decisions/email-password-auth.md) | Пароль рядом с четырьмя OAuth-провайдерами: чужая установка не должна зависеть от регистрации приложения в Google |
| [platform-admin-mcp.md](decisions/platform-admin-mcp.md) | Мета-агент и MCP-клиент умеют всё, что веб-панель: коннектор `platform` покрывает `/manage/**` целиком |
| [dbos-ids-only.md](decisions/dbos-ids-only.md) | Чекпоинт DBOS хранит ссылку, переписка — у control-api: вызов модели и тулы становятся шагами рана, реплей перечитывает по id |
| [llm-streaming.md](decisions/llm-streaming.md) | Ответ модели читается по мере генерации: пауза между чанками отличает «завис» от «думает», ретраи — в один слой |
| [provider-turn-envelope.md](decisions/provider-turn-envelope.md) | Что уезжает обратно провайдеру в assistant-ходе: происхождение решает содержимое, провайдер — чего стоит отсутствие |
| [connector-job-concurrency.md](decisions/connector-job-concurrency.md) | Сколько джоб узел берёт разом: потолок на узле, а не на установке, и почему непрерывный опрос его не касается |
| [run-fairness.md](decisions/run-fairness.md) | Шумный пользователь занимает слоты модели: квота — бюджет, лимитер — поток, а доли в моменте не считает никто |
| [python-interpreter.md](decisions/python-interpreter.md) | Код агента на Python: код-режим на интерпретаторной песочнице без исходящей сети и интерпретатор данных как ядро Jupyter в gVisor — два продукта, а не один |
| [skill-connector-requirements.md](decisions/skill-connector-requirements.md) | Навык объявляет экземпляр, а не код: ключ требования, параметры MCP и правила доступа; мастер подключения получает план, а не догадки |
| [content-taxonomy.md](decisions/content-taxonomy.md) | Категории и теги каталога: одна ось «о чём это» на навыки и пресеты, закрытый словарь тегов на остальное, дозаполнение засеянных установок |
| [language-catalogs.md](decisions/language-catalogs.md) | Пресеты и навыки по языкам: языковые версии — самостоятельные записи с ключом «имя + язык», а не переводы; язык запроса — `Accept-Language` |
| [public-catalog.md](decisions/public-catalog.md) | Публичный каталог пресетов агентов и навыков без авторизации (только описания) и листинги `/manage` по языку интерфейса |
| [outbound-tls-trust.md](decisions/outbound-tls-trust.md) | Корень, которого нет в `cacerts`: штатный набор якорей плюс наш, по умолчанию выключенный, и почему доверие живёт у установки, а не у подключения |
| [reply-address-in-channels.md](decisions/reply-address-in-channels.md) | Куда уходит ответ: чат — часть снимка каналов рана, а не последний вход сессии, поэтому событие в разговоре не сбивает адрес |
| [egress-proxy.md](decisions/egress-proxy.md) | Заблокированные из России LLM, MCP и Telegram: системный HTTP-прокси только для хостов из списка оператора, и почему гард адреса для них проверяет прокси, а не цель |
| [files-and-pages.md](decisions/files-and-pages.md) | `agf_` — документ, а не снимок: версии файла, закрепление отправленного и коннектор `files` |
| [agent-greeting.md](decisions/agent-greeting.md) | Пустой чат подсказывает, о чём спросить: приветствие и подсказки агента копируются из пресета, подсказки навыков вычисляются по привязкам и гейту, у таблицы — только состояние |
| [connector-views.md](decisions/connector-views.md) | Интерактивная панель вместо текста: формат вью из MCP Apps, место лаунчера диктует ось владельца данных, а тулы панель зовёт от имени агента — второй поверхности исполнения не заводим |
| [context-compaction.md](decisions/context-compaction.md) | Длинное окно истории сжимается сводкой: SYSTEM-ход журнала у первого дословного рана, порог по первому вызову модели, считает control-api разовым вызовом `ROUTINE`, а не агент |
| [context-budget.md](decisions/context-budget.md) | Бюджет контекста рана: эффективный потолок окна для 1M-моделей и микрокомпакция воркера — старые выводы тулов заменяются заглушкой по `usage.promptTokens` прошлого вызова |
| [agent-sessions-connector.md](decisions/agent-sessions-connector.md) | Коннектор `sessions`: параллельные сессии блоком в user-prompt, `search_messages` по журналу ходов, скрытый `compact` ставит сводку и заголовок — модели `set_title` не дан |
| [session-events.md](decisions/session-events.md) | Живые события сессий в `user:{userId}`: `session.created`/`session.updated` и строка контакта `webchat.agent.updated` — строка целиком после коммита вместо прибавочного `webchat_activity` |
| [realtime-notifications.md](decisions/realtime-notifications.md) | Уведомления через Centrifugo в одном пакете `realtime`: имена каналов, типизированные события, публикация только после коммита и без влияния на логику; `webchat:` сливается в `user:` |
| [web-search.md](decisions/web-search.md) | Коннектор `web`: поиск на Yandex Search API с платформенным ключом и лимитом, который задаёт администратор, чтение страницы в markdown; поставщик, извлечение текста и конвертер — заменяемые стратегии |
| [ssh-connector.md](decisions/ssh-connector.md) | Коннектор `ssh`: разовые команды на конкретном сервере из `control-api`, обязательный host-key fingerprint, никаких автоматических повторов и постоянного shell |
| [skills-for-connection.md](decisions/skills-for-connection.md) | Какие навыки подходят конкретному подключению: несекретные поля формы подключения хранятся открыто, и навык находит экземпляр SQL-условием `params @>`, а не вычислением в коде коннектора; что секретно, решает объявление полей коннектора |
| [time-settings.md](decisions/time-settings.md) | Часовой пояс агента: настройка коннектора `time` на привязке, а пока её нет — UTC |
| [signup-quota.md](decisions/signup-quota.md) | Суточная квота на впуск новых аккаунтов: кто получает доступ сразу, а кто ждёт администратора |
| [llm-providers-ru.md](decisions/llm-providers-ru.md) | Российские LLM-провайдеры: кого ещё звать в каталог и в каком порядке — разбор рынка по живым API |
| [skill-jobs.md](decisions/skill-jobs.md) | Расписание в навыке: кто объявляет фоновую задачу агента — коннектор `@Job` или сам навык |
| [progressive-disclosure.md](decisions/progressive-disclosure.md) | Постепенное раскрытие контекста: тела навыков и схемы тулов уезжают по требованию, а не все сразу в каждом ране |
| [mcp-server-oauth.md](decisions/mcp-server-oauth.md) | OAuth на MCP-сервере: подключение по одной ссылке, CIMD в первой фазе, DCR — под вопросом |
| [agent-llm-purpose-chain.md](decisions/agent-llm-purpose-chain.md) | Несколько провайдеров у агента на одно назначение: назначение — ось, привязки — упорядоченная цепочка, выбирается первая пригодная, платформа — только когда явных привязок нет |
| [platform-llm-purposes-and-agent-source.md](decisions/platform-llm-purposes-and-agent-source.md) | Платформенные назначения — цепочки «провайдер + модель» на уровне платформы; режим агента «платформа или свои ключи» убирает смешанные цепочки и делает плательщика явным |
| [app-skills.md](decisions/app-skills.md) | Приложение приносит свой навык: код/название/версия клиента вместо метки экземпляра, текст из линковки обновляется до первой правки пользователя, origin-подключение как селектор экземпляра |
| [app-probe.md](decisions/app-probe.md) | Доступность подключённого приложения: проба сообщением по каналу и ответ отдельным HTTP-методом, замер лага по меткам T0–T3, поле `apps.probe` вместо таблицы; вызов тулов от пробы не зависит, проба — команда, а не уведомление |
| [connection-skills.md](decisions/connection-skills.md) | Навыки подключения: приложение объявляет карту навыков в `connection_skills`, в `skills` живут пользовательские копии со связью `connection_skill_id`; несколько навыков на приложение, стартеры, expand/contract-миграция |
| [skill-binding-opens-internal-connectors.md](decisions/skill-binding-opens-internal-connectors.md) | Привязка навыка открывает внутренние коннекторы: строка-режим — единственный легальный экземпляр, внешние выбирает пользователь, удаление навыка грант не снимает |
| [connector-presets.md](decisions/connector-presets.md) | Каталог MCP-подключений: скопированные JSON-файлы `seed/connectors/mcp/` — источник истины, база — проекция для карточек и формы; переводы отдельной таблицей, поиск SQL `LIKE`, `availability` — один код доступности, вычисляемый при сиде |
| [tool-wait-events.md](decisions/tool-wait-events.md) | Конец ожидания инструмента по событию: отцепка только при входящем в сессии, потолок вместо таймаута, уведомления из control-api в воркер через durable-сообщения DBOS |
| [mcp-oauth-dcr.md](decisions/mcp-oauth-dcr.md) | Клиентская идентичность OAuth в MCP: CIMD остаётся основным, DCR — фолбэк для серверов без него; DCR-клиент живёт в секрете коннекции вместе с грантом, без отдельной таблицы регистраций |
| [mcp-skills.md](decisions/mcp-skills.md) | Навыки через MCP: свои отдаём внешнему клиенту как Agent Skills, чужие принимаем как капабилити подключения рядом с тулами, а не как пользовательские навыки |
| [mcp-skills-inbound.md](decisions/mcp-skills-inbound.md) | Входящие навыки MCP: манифест и frontmatter сохраняются сразу, `SKILL.md` и файлы читаются лениво и проверяются по SHA-256; текст кэшируется в БД, бинарное — в `BlobStore`, а не в `files`/`agf_` |
| [llm-quota-by-purpose.md](decisions/llm-quota-by-purpose.md) | Заменено решением [usage-accounting.md](decisions/usage-accounting.md): ось назначения сохранилась, но единицей стали очки, метрика `REQUESTS` не заводилась, лимиты живут в тарифных планах |
| [usage-accounting.md](decisions/usage-accounting.md) | Единый учёт в очках (сотая доллара): окна 5ч/7д, `payer` в учёте; единственный лимит — тарифный план, квоты удалены; механику окна заменило [usage-windows.md](decisions/usage-windows.md); заменяет [llm-quota-by-purpose.md](decisions/llm-quota-by-purpose.md) |
| [usage-plans.md](decisions/usage-plans.md) | Тарифные планы: два окна, лимит и потолки разрезов в очках, `free` по умолчанию, `payer` отделяет платформенные траты от BYOK; ресурсные квоты заменены потолками планов |
| [usage-windows.md](decisions/usage-windows.md) | Окна 5ч/7д привязаны к первому списанию и сбрасываются залпом: балансовая строка на разрез вместо бакета и хвоста журнала, точный момент сброса в отказе, платный сброс пятичасового лимита; заменяет подсчёт из [usage-accounting.md](decisions/usage-accounting.md) |
| [usage-analytics.md](decisions/usage-analytics.md) | Использование плана и давление лимита считаются из журнала: атрибуция по текущему назначению, скользящие пики по часовым бакетам, BYOK отдельно; схема не менялась |
| [inactive-users-suspension.md](decisions/inactive-users-suspension.md) | Неактивный пользователь: активность — авторизованный вызов `/manage`, порог из тарифного плана (`free` — 7 дней, `NULL` — никогда), свип паузит задачи и маршрутизацию, `/mcp` отвечает `ACCOUNT_INACTIVE`, возврат автоматический |
| [message-error-codes.md](decisions/message-error-codes.md) | Коды ошибок в сообщениях каналов: необязательный дескриптор `{code, params}` едет с ERROR-сообщением до канала, коды квоты и уведомлений воркера, Telegram рисует кнопку по коду |
| [plan-gift.md](decisions/plan-gift.md) | Подарочный тарифный план: выдача выбранного плана на 30 дней, ленивое истечение срока и откат на `free`, журнал смен плана, один подарок на пользователя, публичный список планов без авторизации |
| [agent-rest-surface.md](decisions/agent-rest-surface.md) | REST-поверхность внешнего агента: привязка, пригодность и ABAC на всех эндпойнтах `/agent/**`; `connectorCode` выводится из подключения |
| [plan-enabled.md](decisions/plan-enabled.md) | Включение и отключение плана админом: флаг `enabled` как у других сущностей, отключённый план скрыт из публичного списка и не дарится, действующие назначения продолжают работать |
| [deferred/](decisions/deferred/) | Разобрано, но не сделано: [mail](decisions/deferred/mail.md), [terminal](decisions/deferred/terminal.md), [terminal-app](decisions/deferred/terminal-app.md), [a2a-external-agents](decisions/deferred/a2a-external-agents.md), [pluggable-connectors](decisions/deferred/pluggable-connectors.md), [llm-inference-proxy](decisions/deferred/llm-inference-proxy.md), [matrix-connector](decisions/deferred/matrix-connector.md), [page-publishing](decisions/deferred/page-publishing.md), [agent-skill-references](decisions/deferred/agent-skill-references.md), [workflow-connector](decisions/deferred/workflow-connector.md) |

## Как ведётся документация

Разделы отличаются не темой, а сроком жизни — от этого зависит, что и где заводить.

| Куда | Что там лежит | Когда заводится | Когда исчезает |
|---|---|---|---|
| `architecture/`, `contracts/`, `services/`, `connectors/`, `operations/` | как система устроена **сейчас** | вместе с подсистемой | не исчезает, правится вместе с кодом |
| `development/` | конвенции кода и как его менять | вместе с конвенцией | не исчезает, правится вместе с кодом |
| `decisions/` | что и почему решено, включая отвергнутые варианты | **до** кода, как только работа длиннее одного присеста | не исчезает, меняет статус |
| `tmpspec/` | дельта этой работы для соседней команды (фронт, Android, devops) | когда работа задевает клиента | удаляется, когда клиент выкатил |
| [roadmap.md](roadmap.md) | что впереди и в каком порядке | — | строка уходит, когда работа сделана |

Шапка с датами есть только у `decisions/`: там она означает состояние решения. У остальных
разделов её нет намеренно — «когда правили» знает git, а проставленное руками `updated:` устаревает
на второй неделе.

### Жизненный цикл решения

Долгая работа начинается с документа в `decisions/`, а не с кода. Даты в шапке берутся из git:
`created` — первый коммит с документом, `implemented` — коммит, которым решение доехало до кода.

| status | Значит |
|---|---|
| `analysis` | разобрано, решения ещё нет |
| `accepted` | решено, к коду не приступали |
| `partial` | часть доехала; в тексте сказано, какая именно и где проходит граница |
| `implemented` | доехало целиком |
| `deferred` | не делаем сейчас; документ переезжает в `decisions/deferred/`, пункт в roadmap остаётся |

У `partial` и `implemented` дата `implemented` обязательна — это дата первой посадки. У `deferred`
при пересмотре ставится `updated`.

Секция `## План` с чекбоксами внутри документа — рабочий список задач. Он переживает и перерыв в
работе, и смену исполнителя, чего не умеет ни один чат.

Новый документ в `decisions/` добавляется строкой в таблицу выше — с подводкой своими словами, а не
пересказом заголовка. Пункт roadmap документа не требует: если требовать, список перестанут
пополнять.


---

Большая часть документации написана по-русски; код, комментарии и [AGENTS.md](../AGENTS.md) — по-английски.
