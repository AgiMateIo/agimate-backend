---
status: implemented
created: 2026-12-15
implemented: 2026-12-15
---

# Подарочный тарифный план: выдать выбранный план на 30 дней и вернуть на `free`

## Задача

Проверяем, готовы ли пользователи платить за платные тарифы. Фронт ведёт полноценный флоу
покупки — показ планов, выбор плана, выбор способа оплаты, финальная кнопка «оплатить». На
финальном шаге реальный платёж не проходит: пользователь получает выбранный план в подарок с
сообщением, что платные тарифы пока недоступны. Ценность — в воронке до финального шага; что
делать на бэкенде для аналитики воронки, решается отдельно.

Фронт уже знает список планов и цены, поэтому бэкенд каталог цен не заводит: планы — это
данные в `usage_plans`, платные создаёт оператор через админский API.

## Принятые решения

- **План — данные, а не код.** Коды `start`/`pro` в коде не появляются; системный только `free`
  (`is_system`). Подарок принимает `planId` из публичного списка и отклоняет системные планы.
- **Публичный список планов без авторизации:** `GET /public/plans/` — не-системные планы с
  `id`, `code`, `name`, лимитами и потолками. Цены и описания живут на фронте по `code`.
  Путь не под `/manage`: контроллер попадает в `publicSecurityFilterChain`, а не в
  `JWT_CHAIN_PATHS`.
- **Срок действия назначения** — `user_usage_plans.expires_at`: `NULL` — бессрочно (админское
  назначение), у подарка — `assigned_at + 30 дней` (один момент `now` на всё назначение). Действует
  строка, пока `expires_at IS NULL OR expires_at > now()`; истёкшая — пользователь на `free`.
  Истечение **ленивое**: срок учитывают `UsagePlanService.definition` и свип неактивности
  (`UserActivityRepository.THRESHOLDS_CTE`), джобы-сметателя нет.
- **Источник назначения** — `user_usage_plans.source` (`ADMIN`/`GIFT`). Отдельного значения
  «снято» нет: снятие — это изменение плана, а не происхождение нового.
- **История смен** — append-only таблица `user_plan_changes` с причиной:
  `ADMIN_ASSIGN`, `ADMIN_UNASSIGN`, `GIFT_GRANT`. Истечение по сроку в журнал не пишется — оно
  выводится из `expires_at` последней выдачи. `from_plan_id`/`to_plan_id` ссылаются на
  `usage_plans`, включая `free`; переход «план не изменился» строку не пишет.
- **Подарок один на пользователя навсегда.** Гарантия — частичный уникальный индекс
  `uq_user_plan_changes_user_id_gift ON user_plan_changes (user_id) WHERE cause = 'GIFT_GRANT'`;
  повторная выдача (в том числе после истечения срока) отвечает 409.
- **Подарок — только пользователю без активного не-системного плана.** Действующее админское
  назначение или ещё действующий подарок дают 409; выбранный план не меняется. Явное назначение
  системного `free` подарку не мешает.
- **План, на который ссылается история смен, удалить нельзя** — 409: внешние ключи
  `user_plan_changes` не дают удалить строку `usage_plans`, и вместо 500 админ получает понятный
  отказ.
- **Выдача сбрасывает окна при повышении лимитов** — через существующий
  `UsagePlanAssignmentService` с причиной `UPGRADE` и `actorId = null`.
- **Ручка подарка — `POST /manage/usage-plan/gift`** в существующем
  `ManageUsagePlanController`: путь `ManageUsagePlanController.PATH + "/**"` уже в
  `JWT_CHAIN_PATHS`, `SecurityConfig` для неё не меняется. Ответ — обзор плана
  (`UsagePlanOverviewResponse`) после выдачи.

## Модель данных

Миграция `db/changelog/updates/2026/12/15-02-plan-gift.xml`:

### `user_usage_plans`

| Колонка | Тип | Смысл |
|---|---|---|
| `expires_at` | `TIMESTAMP` | когда назначение перестаёт действовать; `NULL` — бессрочно |
| `source` | `TEXT NOT NULL DEFAULT 'ADMIN'` | происхождение назначения: `ADMIN`, `GIFT` |

Check-констрейнт `chk_user_usage_plans_source`: `source IN ('ADMIN', 'GIFT')`. Существующие
строки получают `ADMIN` и `NULL` миграцией.

### `user_plan_changes`

| Колонка | Тип | Смысл |
|---|---|---|
| `id` | `UUID` | первичный ключ, `uuidv7()` |
| `changed_at` | `TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP` | момент изменения (UTC) |
| `user_id` | `UUID` | пользователь; внешнего ключа нет |
| `from_plan_id` | `UUID NOT NULL` | план до изменения (`free` — если пользователь был на нём) |
| `to_plan_id` | `UUID NOT NULL` | план после изменения |
| `actor_id` | `UUID` | оператор для админских действий; `NULL` у подарка |
| `expires_at` | `TIMESTAMP` | срок выданного плана; `NULL` — бессрочно |
| `cause` | `TEXT NOT NULL` | `ADMIN_ASSIGN`, `ADMIN_UNASSIGN`, `GIFT_GRANT` |

- FK `from_plan_id`/`to_plan_id` → `usage_plans(id)`.
- Check `chk_user_plan_changes_cause` по словарю `cause`.
- Check `chk_user_plan_changes_from_plan_id_to_plan_id`: `from_plan_id <> to_plan_id`.
- Индекс `idx_user_plan_changes_user_id_changed_at (user_id, changed_at)` для истории пользователя.
- Индексы `idx_user_plan_changes_from_plan_id`, `idx_user_plan_changes_to_plan_id` под проверку
  удаления плана и внешние ключи.
- Частичный уникальный индекс `uq_user_plan_changes_user_id_gift (user_id) WHERE cause = 'GIFT_GRANT'`.

`user_usage_plans` остаётся с первичным ключом `user_id`: одна строка на пользователя.
Частичный индекс «одно активное назначение» с `now()` в Postgres невозможен (предикат должен
быть IMMUTABLE), поэтому источник истины по истории — журнал, а по текущему плану — строка
назначения с проверкой срока при чтении.

## Поток выдачи подарка

```
POST /manage/usage-plan/gift {planId}
  └─ PlanGiftService.grant(userId, planId)                       @Transactional
       ├─ UsagePlanService.plan(planId)                         404, если плана нет
       ├─ plan.isSystem()                                       400: системный план не дарится
       ├─ UserPlanChangeRepository.existsByUserIdAndCause(GIFT_GRANT)
       │                                                        409: подарок уже выдан
       ├─ UsagePlanService.definition(userId).assigned()        409: уже есть активный план
       └─ UsagePlanAssignmentService.assignGift(userId, planId, now, now + 30 дней)
            ├─ UsagePlanService.assignGift(userId, planId, now, now + 30 дней)
            │    ├─ upsert user_usage_plans: source=GIFT, expires_at, assigned_by=null
            │    └─ insert user_plan_changes: cause=GIFT_GRANT (saveAndFlush)
            └─ сброс обоих окон при повышении лимитов (UPGRADE, actor=null)
  └─ 200 + UsagePlanOverviewResponse
```

- Админское `assign` пишет `source = ADMIN`, `expires_at = null`, причину `ADMIN_ASSIGN`,
  `actor_id` — оператор.
- `unassign(userId, actorId)` при действующем плане пишет `ADMIN_UNASSIGN` в `free` с
  `actor_id` оператора; если действующего плана нет (строки нет или срок истёк) — строки
  журнала нет.
- Гонка двух одновременных подарков отсекается уникальным индексом: `saveAndFlush` бросает
  `DataIntegrityViolationException`, `PlanGiftService` переводит его в 409.
- При истечении срока строка `user_usage_plans` остаётся; следующий `assign` её перезаписывает,
  `unassign` удаляет.

## Отвергнутые варианты

- **Отдельная таблица `plan_gifts`** — дублирует журнал: одноразовость и так гарантирует
  частичный уникальный индекс по `GIFT_GRANT`.
- **Одна колонка `source` без журнала** — теряется история планов и невозможно отличить
  повторный подарок после смены плана админом.
- **Джоба-сметатель по `expires_at`** — расхождение до запуска, дубли на репликах и молчаливый
  отказ; проверка при чтении — единственный источник истины.
- **Цены и описания планов на бэкенде** — фронт уже ведёт каталог с ценами; бэкенд отдаёт
  только реальные лимиты и потолки и правится через админку без релиза.
- **Публичный список под `/manage`** — неавторизованный пользователь получал бы 401.

## Границы

- Реальные платежи, списания и статусы подписок (`past_due`, `canceled` и т. п.) не заводятся —
  это задача будущих платных тарифов.
- Инструмент аналитики воронки и события шагов флоу в это решение не входят.
- Просроченная строка в `user_usage_plans` остаётся до следующего назначения; аналитика планов
  (`UsageQueryRepository`) пока учитывает такие строки как действующие — отдельная задача при
  необходимости. Свип неактивности срок уже учитывает.
- Журнал нужен для одноразовости подарка; удаление плана, упомянутого в журнале, запрещено
  навсегда — чистка журнала не входит в это решение.
- Бэкфилла истории по существующим назначениям нет: журнал начинается с выкатки.

## План

Полный пошаговый план с тестами и коммитами — `docs/superpowers/plans/2026-12-15-plan-gift.md`.

- [x] Схема: `expires_at` и `source` у назначения, таблица `user_plan_changes`, перечисления,
      сущность и репозиторий
- [x] Действующее назначение по сроку в `UsagePlanService.definition`
- [x] Журнал смен и источник при `assign`, `assignGift`, `unassign`; запрет удаления плана из истории
- [x] `PlanGiftService`: один подарок на 30 дней, проверки, сброс окон при повышении
- [x] Публичный `GET /public/plans/` без авторизации
- [x] `POST /manage/usage-plan/gift` с ответом-обзором плана
- [x] Сборка и тесты, статус решения обновлён
