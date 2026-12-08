# Тарифные планы: план реализации

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Дать пользователю личный лимит в очках на двух скользящих окнах (`FIVE_HOURS`, `WEEK`) с потолками разрезов: таблицы планов и назначений, админский CRUD, вывод плательщика при списании, подсчёт расхода плана, `PlanQuotaEnforcer` и API обзора.

**Architecture:** План — три таблицы (`usage_plans`, `usage_plan_limits`, `user_usage_plans`); пользователь без назначения живёт на системном `free`, который создаёт миграция. Плательщик (`PLATFORM`/`USER`) выводится в `UsageMeter` по владельцу провайдера и хранится в строке учёта, поэтому расход плана — это `SUM(points) WHERE payer = 'PLATFORM'`. `PlanTotalsService` считает обе суммы окон тем же приёмом, что `UsageTotalsService`: целые 3-часовые бакеты плюс хвост журнала по границам окон. `PlanQuotaEnforcer` проверяет общий лимит, затем потолки вызова; ресурсные квоты из `usage_quotas` удаляются, там остаются только квоты провайдеров.

**Tech Stack:** Java 25, Spring Boot 4, PostgreSQL 18, Liquibase, JPA/Hibernate, JUnit 5 + Mockito, Gradle.

**Spec:** `docs/decisions/usage-plans.md`

## Global Constraints

- **Один выпуск, без переноса старых данных.** Строки учёта до выкатки получают `payer = 'USER'`, то есть план считает с нуля. Ресурсные квоты удаляются, а не переносятся. Списания, которые старые поды делают во время выкатки, могут потеряться, и раны, запущенные в этот момент, могут упасть — это принято. Промежуточные коммиты выкатывать безопасно, но проверка плана включается только в Task 8.
- Код, комментарии и коммиты — по-английски; `docs/` и `@DisplayName` — по-русски.
- Тесты — только JUnit 5 + Mockito (`@ExtendWith(MockitoExtension.class)`, `@Nested`, package-private класс, русский `@DisplayName`). Без `@SpringBootTest`, `@DataJpaTest`, Testcontainers, H2. Констрейнты и миграции проверяются на клоне базы.
- Миграции: `services/control-api/src/main/resources/db/changelog/updates/YYYY/MM/DD-NN-name.xml`; комментарии — XML `<!-- -->`; `updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP`; в bulk-`UPDATE`/upsert `updated_at` пишется явно.
- `TEXT` вместо `VARCHAR(n)`, `columnDefinition = "TEXT"`; enum — `@Enumerated(EnumType.STRING)`; FK — плоский `UUID` без ассоциаций; уникальные ключи, выразимые в JPA, дублируются в `@Table(uniqueConstraints = …)` тем же именем, что в changelog.
- ID — `@Generated @ColumnDefault("uuidv7()")`.
- DI — конструктор через `@RequiredArgsConstructor`; `@Autowired` не используется.
- HTTP: контроллер отдаёт `public static final String PATH`; DTO — records `*Request`/`*Response` с `@Schema(description = …)` на записи и на каждом поле; ответ — `SuccessResponse.ok/empty`; ошибки — `*StatusException` (400 `BadRequestStatusException`, 404 `NotFoundStatusException`, 409 `ConflictStatusException`); коллекционный путь заканчивается `/`.
- Каждый новый `/manage/**`-контроллер, кроме `/manage/admin/**`, добавляется в `SecurityConfig.JWT_CHAIN_PATHS`.
- Время — UTC, `LocalDateTime`; JVM уже закреплена в UTC.
- Не логировать секреты и пользовательский контент; только id.
- Без `Co-Authored-By`. Коммит: `<type>: <object> — <delta>`, subject ≤ 72, lower case после двоеточия.
- YAGNI: никаких полей «на будущее»; LLM на ключах пользователя (BYOK) в план не входит ни числителем, ни знаменателем.

## Review Focus

Пять условий, которые легче всего сломать; каждое прибито тестом в задаче, которая владеет кодом.

1. **Нет `free` — не безлимит.** Пользователь без назначения обязан получить `free`; если строки нет, `definition()` бросает `IllegalStateException`, а не пропускает вызов (Task 2).
2. **Хвост журнала ровно на границе бакета.** Пятичасовое окно, начавшееся ровно на границе, не читает свой хвост — иначе сумма окна считается дважды; недельный хвост читается всё равно (Task 5).
3. **BYOK не тратит план.** Агент на своих ключах не получает отказа плана, а его строки учёта несут `payer = USER` и не попадают в `usedPoints` (Task 4, Task 8).
4. **Перерасход показывается, а не обрезается.** `remainingPoints` отрицательный, `percentOfLimit` больше 100, `percentOfCap` при отсутствии потолка `null`, а не 0 (Task 6).
5. **Два исчерпанных окна — сообщение о недельном.** Иначе пользователь переждёт пятичасовое и снова получит отказ (Task 7).

---

## Структура файлов

| Файл | Ответственность |
|---|---|
| `database/entities/UsagePlan.java`, `UsagePlanLimit.java`, `UserUsagePlan.java` | строки планов, лимитов и назначений |
| `database/enums/UsagePayer.java` | `PLATFORM` / `USER` |
| `database/projections/PlanUsageRowProjection.java` | строка агрегата обоих окон по разрезу |
| `database/repositories/UsagePlanRepository.java`, `UsagePlanLimitRepository.java`, `UserUsagePlanRepository.java` | доступ к трём таблицам |
| `service/usage/plan/UsagePlanService.java` | валидация, CRUD, назначения, выбор плана пользователя |
| `service/usage/plan/SliceKey.java`, `PlanCaps.java` | ключ разреза и единственное правило «какой потолок покрывает какой разрез» |
| `service/usage/plan/PlanTotalsService.java` | суммы обоих окон; бакеты + хвосты журнала |
| `service/usage/plan/PlanQuotaEnforcer.java` | общий лимит, затем потолки вызова |
| `service/usage/plan/UsagePlanViewService.java` | обзор плана для пользователя и админа |
| `service/usage/QuotaTexts.java` | русские названия окон, назначений и инструментов для отказов обоих enforcer'ов |
| `controller/manage/ManageUsagePlanController.java` | `GET /manage/usage-plan/` |
| `controller/manage/admin/ManageAdminUsagePlansController.java` | CRUD планов и назначений |
| `controller/manage/admin/ManageAdminUsagePlanController.java` | `GET /manage/admin/usage-plan/{userId}/` |
| `controller/manage/dto/usage/plan/*.java` | DTO планов и обзора |

Пакет `service/usage/plan` — новый: всё, что читает планы, живёт рядом, а `service/usage` остаётся про учёт.

---

### Task 1: Схема планов, `free`, сущности и репозитории

**Files:**
- Create: `services/control-api/src/main/resources/db/changelog/updates/2026/12/08-01-usage-plans.xml`
- Create: `.../database/entities/UsagePlan.java`, `UsagePlanLimit.java`, `UserUsagePlan.java`
- Create: `.../database/repositories/UsagePlanRepository.java`, `UsagePlanLimitRepository.java`, `UserUsagePlanRepository.java`

**Interfaces:**
- Produces: `UsagePlan` (`id`, `code`, `name`, `isSystem`), `UsagePlanLimit` (`id`, `planId`, `window: SlidingWindow`, `limitPoints: BigDecimal`, `resource: UsageResource`, `modelPurpose`, `connectorCode`, `toolName`), `UserUsagePlan` (`userId`, `planId`, `assignedAt`, `assignedBy`);
  `UsagePlanRepository.findByCode(String): Optional<UsagePlan>`, `existsByCode(String): boolean`;
  `UsagePlanLimitRepository.findAllByPlanId(UUID): List<UsagePlanLimit>`, `findAllByPlanIdIn(Collection<UUID>): List<UsagePlanLimit>`, `deleteAllByPlanId(UUID)`;
  `UserUsagePlanRepository.findByUserId(UUID): Optional<UserUsagePlan>`, `countByPlanId(UUID): long`;
  в базе — план `free` с двумя общими лимитами и потолком `TOOL`.

- [ ] **Step 1: Написать changelog `08-01-usage-plans.xml`**

Три changeSet: таблицы с индексом, check-констрейнт формы, сид `free`.

```sql
CREATE TABLE usage_plans (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    code TEXT NOT NULL,
    name TEXT NOT NULL,
    is_system BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_usage_plans_code UNIQUE (code)
);

CREATE TABLE usage_plan_limits (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    plan_id UUID NOT NULL,
    window_kind TEXT NOT NULL,
    limit_points NUMERIC(20, 6) NOT NULL,
    resource TEXT,
    model_purpose TEXT,
    connector_code TEXT,
    tool_name TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_usage_plan_limits_key UNIQUE NULLS NOT DISTINCT
        (plan_id, window_kind, resource, model_purpose, connector_code, tool_name),
    CONSTRAINT fk_usage_plan_limits_plan FOREIGN KEY (plan_id)
        REFERENCES usage_plans (id) ON DELETE CASCADE
);

CREATE TABLE user_usage_plans (
    user_id UUID PRIMARY KEY,
    plan_id UUID NOT NULL,
    assigned_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    assigned_by UUID,
    CONSTRAINT fk_user_usage_plans_plan FOREIGN KEY (plan_id) REFERENCES usage_plans (id)
);

CREATE INDEX idx_user_usage_plans_plan_id ON user_usage_plans (plan_id);
```

```sql
ALTER TABLE usage_plan_limits ADD CONSTRAINT chk_usage_plan_limits_shape CHECK (
    limit_points > 0 AND (
           (resource IS NULL AND model_purpose IS NULL AND connector_code IS NULL AND tool_name IS NULL)
        OR (resource = 'LLM' AND connector_code IS NULL AND tool_name IS NULL)
        OR (resource = 'TOOL' AND model_purpose IS NULL
            AND (connector_code IS NULL) = (tool_name IS NULL))
    )
);
```

Сид `free` — миграцией, а не бутстрапом на старте. Liquibase выполняет changeSet один раз, а это и есть «вставить, если нет, и никогда не перезаписывать». Ретрая для двух реплик и бутстрапа, который можно оборвать посередине, здесь нет.

```sql
INSERT INTO usage_plans (code, name, is_system) VALUES ('free', 'Free', TRUE);

INSERT INTO usage_plan_limits (plan_id, window_kind, limit_points, resource)
SELECT p.id, v.window_kind, v.limit_points, v.resource
FROM usage_plans p
CROSS JOIN (VALUES ('FIVE_HOURS', 5,   NULL),
                   ('WEEK',       100, NULL),
                   ('FIVE_HOURS', 2,   'TOOL'),
                   ('WEEK',       40,  'TOOL')) AS v (window_kind, limit_points, resource)
WHERE p.code = 'free';
```

XML-комментарий над сидом: числа стартовые; продукт утверждает их до выкатки. После применения миграции они правятся только через админку, а повторного применения не будет.

- [ ] **Step 2: Написать три сущности**

`UsagePlan extends BaseEntity`: `@Table(name = "usage_plans", uniqueConstraints = @UniqueConstraint(name = "uq_usage_plans_code", columnNames = "code"))`; `@Column(name = "is_system") @Builder.Default private boolean isSystem = false;`. Остальное — как в `ToolTariff`.

`UsagePlanLimit extends BaseEntity`: `planId` — `@Column(name = "plan_id", nullable = false) UUID`; `window` — `@Enumerated(EnumType.STRING) @Column(name = "window_kind", nullable = false, columnDefinition = "TEXT") SlidingWindow` (имя `window`, как в `UsageQuota`: одна колонка — одно имя в модуле); `limitPoints` — `@Column(name = "limit_points", nullable = false, precision = 20, scale = 6) BigDecimal`; `resource` — `@Enumerated(EnumType.STRING) @Column(columnDefinition = "TEXT") UsageResource`; `modelPurpose`, `connectorCode`, `toolName` — `TEXT`. Javadoc объясняет, почему `UNIQUE NULLS NOT DISTINCT` не выражается в JPA (как у `UsageCounter`).

`UserUsagePlan` **не** extends `BaseEntity`: у таблицы нет `created_at`/`updated_at`. Поля: `@Id @Column(name = "user_id") UUID userId`, `planId`, `assignedAt LocalDateTime`, `assignedBy UUID`.

- [ ] **Step 3: Написать три репозитория**

Методы — из блока Interfaces. `deleteAllByPlanId` объявляется как `@Modifying @Query("DELETE FROM UsagePlanLimit l WHERE l.planId = :planId")`, а не derived. Derived-удаление выполнилось бы во флаше после вставок и упёрлось бы в `uq_usage_plan_limits_key`; к тому же в проекте нет ни одного derived-`deleteAllBy`.

- [ ] **Step 4: Проверить компиляцию**

Run: `cd services && ./gradlew :control-api:compileJava`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Коммит**

```bash
git add services/control-api/src/main/resources/db/changelog/updates/2026/12/08-01-usage-plans.xml \
        services/control-api/src/main/java/ru/agimate/controlapi/database/entities/UsagePlan*.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/entities/UserUsagePlan.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/repositories/UsagePlan*.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/repositories/UserUsagePlanRepository.java
git commit -m "feat: usage plans — tables, the seeded free plan, entities and repositories"
```

---

### Task 2: `UsagePlanService` — валидация, CRUD, назначения

**Files:**
- Create: `.../service/usage/plan/UsagePlanService.java`
- Test: `.../service/usage/plan/UsagePlanServiceTest.java`

**Interfaces:**
- Consumes: три репозитория из Task 1, бин `Clock` (`ClockConfig`)
- Produces:
  - `record PlanLimits(BigDecimal fiveHours, BigDecimal week)` с `BigDecimal of(SlidingWindow window)`
  - `record PlanCapSpec(SlidingWindow window, BigDecimal limitPoints, UsageResource resource, String modelPurpose, String connectorCode, String toolName)`
  - `record PlanCreate(String code, String name, PlanLimits limits, List<PlanCapSpec> caps)`
  - `record PlanUpdate(String name, PlanLimits limits, List<PlanCapSpec> caps)`
  - `record PlanDefinition(UsagePlan plan, boolean assigned, PlanLimits limits, List<UsagePlanLimit> caps)`
  - `record PlanView(UsagePlan plan, PlanLimits limits, List<UsagePlanLimit> caps, long assignments)`
  - `PlanDefinition definition(UUID userId)`, `UsagePlan plan(UUID planId)`, `List<PlanView> list()`, `PlanView create(PlanCreate spec)`, `PlanView update(UUID planId, PlanUpdate spec)`, `void delete(UUID planId)`, `void assign(UUID userId, UUID planId, UUID assignedBy)`, `void unassign(UUID userId)`

- [ ] **Step 1: Написать падающий тест `UsagePlanServiceTest`**

Каждый отказ проверяется через `assertThrows` с конкретным типом исключения.

```java
@Nested
@DisplayName("Валидация плана")
class Validation {
    // «план без одного окна — 400»
    // «потолок больше лимита своего окна — 400»
    // «два потолка на один разрез и окно — 400»
    // «нулевой или отрицательный лимит — 400»
    // «код плана не по шаблону ^[a-z0-9][a-z0-9_-]{1,31}$ — 400»
    // «код уже занят — 409»
}

@Nested
@DisplayName("Удаление и назначение")
class Lifecycle {
    // «системный план удалить нельзя — 400»
    // «план с назначениями удалить нельзя — 409»
    // «план без назначений удаляется»
    // «назначение заменяет прежнее, а не заводит второе»
    // «снятие назначения уводит пользователя на free»
    // «список читает лимиты всех планов одним запросом» — verify(limitRepository).findAllByPlanIdIn(...) один раз
}

@Nested
@DisplayName("Выбор плана пользователя")
class Selection {
    // «явное назначение побеждает free» → definition(user).assigned() == true
    // «без строки назначения — free, assigned == false»
    // «free отсутствует — IllegalStateException, а не безлимит»
}
```

- [ ] **Step 2: Прогнать тест и увидеть падение**

Run: `cd services && ./gradlew :control-api:test --tests "*UsagePlanServiceTest"`
Expected: FAIL — класса нет.

- [ ] **Step 3: Реализовать `UsagePlanService`**

`@Service @RequiredArgsConstructor @Transactional(readOnly = true)`; мутирующие методы — `@Transactional`.

Валидация живёт в одном private-методе `validate(PlanLimits, List<PlanCapSpec>)`:
- оба окна обязательны, иначе 400 «Both window limits are required»;
- каждое значение `> 0`;
- дубликат разреза в одном окне — 400;
- `cap.limitPoints > limits.of(cap.window())` — 400 «Cap exceeds the limit of its window».

`create`: `existsByCode` → 409, код не по шаблону → 400; затем сохраняются план, две строки общих лимитов и потолки. Возвращает `PlanView` из только что сохранённого.

`update`: имя, лимиты и потолки заменяются целиком. Сначала `deleteAllByPlanId` — он выполняется сразу, а не во флаше. Затем вставляются две строки общих лимитов и потолки из тела. `code` и `isSystem` не меняются.

`list`: один `findAllByPlanIdIn` на все планы и `countByPlanId` на план. `PlanView.limits` собирается из строк с `resource == null`, `caps` — из остальных.

`delete`: `isSystem` → 400 `BadRequestStatusException("A system plan cannot be deleted")`; `countByPlanId > 0` → 409 `ConflictStatusException("The plan is assigned to users")`. Лимиты удаляет `ON DELETE CASCADE`.

`assign`: `plan(planId)` (404, если плана нет). Строки пользователя нет — вставить, есть — обновить `planId`/`assignedBy`; `assignedAt = LocalDateTime.now(clock)`.

`definition(userId)`: назначение пользователя, иначе `free` (`assigned = false`). Нет `free` или у плана не хватает общего лимита окна — `IllegalStateException`.

- [ ] **Step 4: Прогнать тест**

Run: `cd services && ./gradlew :control-api:test --tests "*UsagePlanServiceTest"`
Expected: PASS.

- [ ] **Step 5: Коммит**

```bash
git add services/control-api/src/main/java/ru/agimate/controlapi/service/usage/plan/UsagePlanService.java \
        services/control-api/src/test/java/ru/agimate/controlapi/service/usage/plan/UsagePlanServiceTest.java
git commit -m "feat: usage plans — whole-set validation, CRUD and assignments with free as the fallback"
```

---

### Task 3: Админский CRUD планов и назначений

**Files:**
- Create: `.../controller/manage/dto/usage/plan/PlanLimitsRequest.java`, `PlanLimitsResponse.java`, `PlanCapRequest.java`, `PlanCapResponse.java`, `CreateUsagePlanRequest.java`, `UpdateUsagePlanRequest.java`, `UsagePlanResponse.java`, `AssignUsagePlanRequest.java`
- Create: `.../controller/manage/admin/ManageAdminUsagePlansController.java`
- Test: `.../controller/manage/admin/ManageAdminUsagePlansControllerTest.java`

**Interfaces:**
- Consumes: `UsagePlanService` из Task 2
- Produces: `PATH = ManageAdminPaths.PREFIX + "/usage-plans"` с `GET /`, `POST /`, `PATCH /{planId}`, `DELETE /{planId}`, `PUT /assignments/{userId}`, `DELETE /assignments/{userId}`; `UsagePlanResponse.from(UsagePlanService.PlanView)`

- [ ] **Step 1: Написать DTO**

- `PlanLimitsRequest(@NotNull @DecimalMin("0.000001") BigDecimal fiveHours, @NotNull @DecimalMin("0.000001") BigDecimal week)` с `PlanLimits toPlanLimits()`. Два явных поля вместо `Map`: аннотации валидации и OpenAPI-схема так читаемее.
- `PlanCapRequest(@NotNull SlidingWindow window, @NotNull @DecimalMin("0.000001") BigDecimal limitPoints, @NotNull UsageResource resource, String modelPurpose, String connectorCode, String toolName)` с `PlanCapSpec toSpec()`.
- `CreateUsagePlanRequest(@NotBlank String code, @NotBlank String name, @NotNull @Valid PlanLimitsRequest limits, @NotNull List<@Valid PlanCapRequest> caps)`; `UpdateUsagePlanRequest` — то же без `code`.
- `UsagePlanResponse(UUID id, String code, String name, boolean system, PlanLimitsResponse limits, List<PlanCapResponse> caps, long assignments)`; `PlanLimitsResponse(BigDecimal fiveHours, BigDecimal week)`; `PlanCapResponse(SlidingWindow window, BigDecimal limitPoints, UsageResource resource, String modelPurpose, String connectorCode, String toolName)`.
- `AssignUsagePlanRequest(@NotNull UUID planId)`.

- [ ] **Step 2: Написать падающий тест контроллера**

По образцу `ManageAdminUsageQuotaControllerTest`: мок сервиса и прямой вызов методов.

```java
// «список отдаёт лимиты, потолки и число назначений»
// «создание передаёт в сервис оба лимита и потолки и отдаёт план из сервиса»
// «404 сервиса пробрасывается» — assertThrows(NotFoundStatusException)
// «назначение берёт assignedBy из принципала» — verify(service).assign(userId, planId, UUID.fromString(principal.id()))
// «снятие назначения отдаёт пустой ответ» — verify(service).unassign(userId); ответ равен SuccessResponse.empty()
```

- [ ] **Step 3: Прогнать тест и увидеть падение**

Run: `cd services && ./gradlew :control-api:test --tests "*ManageAdminUsagePlansControllerTest"`
Expected: FAIL — контроллера нет.

- [ ] **Step 4: Реализовать контроллер**

`@RestController @RequestMapping(PATH) @RequiredArgsConstructor @Tag(name = "Admin: usage plans", …)`. `assignedBy` берётся из `@AuthenticationPrincipal AgimateUserPrincipal principal` как `UUID.fromString(principal.id())`, как в `ManageUsageBreakdownController`. Путь закрыт админским префиксом, поэтому запись в `JWT_CHAIN_PATHS` не нужна; это стережёт `ManageAdminSectionTest`.

- [ ] **Step 5: Прогнать тест**

Run: `cd services && ./gradlew :control-api:test --tests "*ManageAdminUsagePlansControllerTest" --tests "*ManageAdminSectionTest"`
Expected: PASS.

- [ ] **Step 6: Коммит**

```bash
git add services/control-api/src/main/java/ru/agimate/controlapi/controller/manage/dto/usage/plan \
        services/control-api/src/main/java/ru/agimate/controlapi/controller/manage/admin/ManageAdminUsagePlansController.java \
        services/control-api/src/test/java/ru/agimate/controlapi/controller/manage/admin/ManageAdminUsagePlansControllerTest.java
git commit -m "feat: usage plans — admin CRUD and assignments addressed by plan id and user id"
```

---

### Task 4: `payer` — колонка, индексы, вывод при списании

**Files:**
- Create: `.../database/enums/UsagePayer.java`
- Create: `services/control-api/src/main/resources/db/changelog/updates/2026/12/08-02-usage-payer.xml`
- Modify: `.../database/entities/UsageLog.java`, `UsageCounter.java`, `.../service/usage/UsageCharge.java`, `UsageMeter.java`, `.../database/repositories/UsageLogRepository.java`, `UsageCounterRepository.java`
- Test: `.../service/usage/UsageMeterTest.java` (дополнить)

**Interfaces:**
- Consumes: `LlmProviderRepository.findById(UUID): Optional<LlmProvider>`, `LlmProviderService.isPlatform(LlmProvider): boolean`
- Produces: `UsagePayer { PLATFORM, USER }`; `UsageCharge.payer`; `UsageLogRepository.insertCharge(…, @Param("payer") String payer)`, `UsageCounterRepository.increment(…, @Param("payer") String payer)`

- [ ] **Step 1: Написать changelog `08-02-usage-payer.xml`**

```sql
ALTER TABLE usage_log ADD COLUMN payer TEXT NOT NULL DEFAULT 'USER';
ALTER TABLE usage_log ALTER COLUMN payer DROP DEFAULT;
ALTER TABLE usage_counters ADD COLUMN payer TEXT NOT NULL DEFAULT 'USER';
ALTER TABLE usage_counters ALTER COLUMN payer DROP DEFAULT;

CREATE INDEX idx_usage_counters_user_id_bucket_start_platform
    ON usage_counters (user_id, bucket_start)
    INCLUDE (points, requests, resource, model_purpose, connector_code, tool_name)
    WHERE payer = 'PLATFORM';

CREATE INDEX idx_usage_log_user_id_created_at_platform
    ON usage_log (user_id, created_at)
    INCLUDE (points, resource, model_purpose, connector_code, tool_name)
    WHERE payer = 'PLATFORM';
```

XML-комментарий:
- строки до выкатки получают `USER` — история в план не входит, план считает с нуля; бэкфилла нет сознательно;
- PostgreSQL добавляет колонку с константным умолчанием без перезаписи таблицы;
- `DROP DEFAULT` обязывает каждую запись назвать плательщика: забытый параметр падает на вставке, а не выпадает из плана молча.

- [ ] **Step 2: Написать падающие тесты в `UsageMeterTest`**

В каждом тесте проверяется аргумент `payer` у `insertCharge` и у `increment`.

```java
// «LLM на провайдере системного пользователя — payer PLATFORM»
// «LLM на провайдере пользователя — payer USER»
// «провайдер удалён или не указан — payer USER» — findById → empty / providerId == null
// «платный инструмент — всегда payer PLATFORM, провайдер не читается» — verify(providerRepository, never()).findById(any())
```

- [ ] **Step 3: Прогнать тесты и увидеть падение**

Run: `cd services && ./gradlew :control-api:test --tests "*UsageMeterTest"`
Expected: FAIL — в `UsageCharge` нет `payer`.

- [ ] **Step 4: Реализовать**

`UsageLog`/`UsageCounter`: `@Enumerated(EnumType.STRING) @Column(name = "payer", nullable = false, columnDefinition = "TEXT") private UsagePayer payer;`.

`UsageCharge` получает `UsagePayer payer` последним полем перед `occurredAt`.

`UsageMeter` получает поле `LlmProviderRepository providerRepository`. В `recordLlm`:

```java
UsagePayer payer = report.providerId() == null
        ? warnAndUser("no provider on the LLM report")
        : providerRepository.findById(report.providerId())
                .map(p -> LlmProviderService.isPlatform(p) ? UsagePayer.PLATFORM : UsagePayer.USER)
                .orElseGet(() -> warnAndUser("provider " + report.providerId() + " is gone"));
```

`recordTool` ставит `UsagePayer.PLATFORM`: тариф инструмента платит оператор. `record(...)` передаёт `charge.payer().name()` в `insertCharge` и `increment`; в нативных вставках `payer` добавляется в список колонок и в `VALUES`, а `ON CONFLICT` его не трогает — у одного ключа плательщик всегда один.

- [ ] **Step 5: Прогнать тест**

Run: `cd services && ./gradlew :control-api:test --tests "*UsageMeterTest"`
Expected: PASS.

- [ ] **Step 6: Коммит**

```bash
git add services/control-api/src/main/resources/db/changelog/updates/2026/12/08-02-usage-payer.xml \
        services/control-api/src/main/java/ru/agimate/controlapi/database/enums/UsagePayer.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/entities/UsageLog.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/entities/UsageCounter.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/repositories/UsageLogRepository.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/repositories/UsageCounterRepository.java \
        services/control-api/src/main/java/ru/agimate/controlapi/service/usage/UsageCharge.java \
        services/control-api/src/main/java/ru/agimate/controlapi/service/usage/UsageMeter.java \
        services/control-api/src/test/java/ru/agimate/controlapi/service/usage/UsageMeterTest.java
git commit -m "feat: usage payer — the meter derives the payer from the provider owner on every charge"
```

---

### Task 5: Разрезы, потолки и `PlanTotalsService`

**Files:**
- Create: `.../service/usage/plan/SliceKey.java`, `PlanCaps.java`
- Create: `.../database/projections/PlanUsageRowProjection.java`
- Modify: `.../database/repositories/UsageCounterRepository.java`, `UsageLogRepository.java`
- Create: `.../service/usage/plan/PlanTotalsService.java`
- Test: `.../service/usage/plan/PlanCapsTest.java`, `PlanTotalsServiceTest.java`

**Interfaces:**
- Consumes: `WindowBounds.of(LocalDateTime, Duration)`, `SlidingWindow.duration()`, `UsagePlanLimit`
- Produces:
  - `record SliceKey(UsageResource resource, String modelPurpose, String connectorCode, String toolName)` со `static SliceKey llm(LlmPurpose)`, `static SliceKey tool(String connectorCode, String toolName)`
  - `PlanCaps.covers(UsagePlanLimit cap, SliceKey key): boolean`, `PlanCaps.isGroup(UsagePlanLimit cap): boolean` — единственное место правила «потолок → строки»; им пользуются и обзор (Task 6), и проверка (Task 7)
  - `PlanUsageRowProjection`: `getResource(): String`, `getModelPurpose()`, `getConnectorCode()`, `getToolName()`, `getPoints5h(): BigDecimal`, `getCalls5h(): Long`, `getPointsWeek(): BigDecimal`, `getCallsWeek(): Long`
  - `UsageCounterRepository.planRows(UUID userId, LocalDateTime fromWeek, LocalDateTime currentBucket, LocalDateTime firstFull5h)`, `UsageLogRepository.planTail(UUID userId, LocalDateTime start5h, LocalDateTime firstFull5h, LocalDateTime startWeek, LocalDateTime firstFullWeek)` — оба `List<PlanUsageRowProjection>`
  - `PlanTotalsService.totals(UUID userId): PlanUsage`
  - `PlanUsage(Map<SlidingWindow, WindowSum> windows, List<Row> rows)` с `BigDecimal points(SlidingWindow, Predicate<SliceKey>)`; `WindowSum(BigDecimal points, long calls)`; `Row(SliceKey key, BigDecimal points5h, long calls5h, BigDecimal pointsWeek, long callsWeek)` с `points(SlidingWindow)` и `calls(SlidingWindow)`

- [ ] **Step 1: Написать падающий тест `PlanCapsTest`**

Правило — таблица спеки «Потолок → Строки».

```java
// «потолок назначения покрывает только своё назначение»
// «потолок всех LLM покрывает любое назначение и строку без назначения, но не инструмент»
// «потолок инструмента покрывает только свой connector.tool»
// «потолок всех TOOL покрывает любой инструмент и ни одного LLM»
// «isGroup — истина только у потолка без назначения и без имени инструмента»
```

- [ ] **Step 2: Реализовать `SliceKey` и `PlanCaps`, прогнать тест**

`covers`: ресурсы совпадают; у потолка назначения `modelPurpose` равен ключу, у потолка инструмента совпадают `connectorCode` и `toolName`; групповой потолок покрывает весь ресурс.

Run: `cd services && ./gradlew :control-api:test --tests "*PlanCapsTest"`
Expected: PASS.

- [ ] **Step 3: Написать два нативных запроса**

Запрос счётчиков. Окна вложены, поэтому одна выборка даёт обе суммы:

```sql
SELECT resource, model_purpose, connector_code, tool_name,
       COALESCE(SUM(points)   FILTER (WHERE bucket_start >= :firstFull5h), 0) AS "points5h",
       COALESCE(SUM(requests) FILTER (WHERE bucket_start >= :firstFull5h), 0) AS "calls5h",
       COALESCE(SUM(points), 0)   AS "pointsWeek",
       COALESCE(SUM(requests), 0) AS "callsWeek"
FROM usage_counters
WHERE user_id = :userId
  AND payer = 'PLATFORM'
  AND bucket_start BETWEEN :fromWeek AND :currentBucket
GROUP BY resource, model_purpose, connector_code, tool_name
```

Хвост журнала — только два хвоста, а не вся неделя:

```sql
SELECT resource, model_purpose, connector_code, tool_name,
       COALESCE(SUM(points) FILTER (WHERE created_at >= :start5h), 0)  AS "points5h",
       CAST(COUNT(*) FILTER (WHERE created_at >= :start5h) AS BIGINT)  AS "calls5h",
       COALESCE(SUM(points) FILTER (WHERE created_at < :start5h), 0)   AS "pointsWeek",
       CAST(COUNT(*) FILTER (WHERE created_at < :start5h) AS BIGINT)   AS "callsWeek"
FROM usage_log
WHERE user_id = :userId
  AND payer = 'PLATFORM'
  AND (   (created_at >= :start5h   AND created_at < :firstFull5h)
       OR (created_at >= :startWeek AND created_at < :firstFullWeek))
GROUP BY resource, model_purpose, connector_code, tool_name
```

Два требования к обоим запросам:
- **Алиасы в двойных кавычках.** Без них PostgreSQL свернёт `pointsWeek` в `pointsweek`, интерфейсная проекция не найдёт свойство и отдаст `null`. Ни компиляция, ни мок-тесты этого не поймают.
- **`CAST(COUNT(*) AS BIGINT)`** — чтобы тип совпадал с `Long` в проекции.

- [ ] **Step 4: Написать падающий тест `PlanTotalsServiceTest`**

Моки двух репозиториев и `Clock.fixed`.

```java
// «строки бакетов и хвоста складываются по разрезу» — один SliceKey в двух ответах → одна Row с суммой
// «хвост читается и при выровненном пятичасовом окне» — now = 11:00 (start5h = 06:00 на границе бакета):
//     planTail вызван один раз — недельный хвост существует всегда (7 суток кратны 3 часам, 5 часов — нет)
// «нет строк — нули по обоим окнам и пустой список разрезов»
// «границы окон передаются в запросы» — ArgumentCaptor: fromWeek == firstFullBucket недели, currentBucket == бакет now
// «points(window, predicate) суммирует только подходящие разрезы»
```

- [ ] **Step 5: Реализовать `PlanTotalsService`**

`@Service @RequiredArgsConstructor @Transactional(readOnly = true)`. Одна метка `now = LocalDateTime.now(clock)`, по одному `WindowBounds` на `FIVE_HOURS` и `WEEK`, обе выборки, слияние по `SliceKey`; `windows` — сумма всех строк. Вызовы складываются как `long`, очки — `BigDecimal.add` без округления.

- [ ] **Step 6: Прогнать тесты**

Run: `cd services && ./gradlew :control-api:test --tests "*PlanCapsTest" --tests "*PlanTotalsServiceTest"`
Expected: PASS.

- [ ] **Step 7: Коммит**

```bash
git add services/control-api/src/main/java/ru/agimate/controlapi/service/usage/plan/SliceKey.java \
        services/control-api/src/main/java/ru/agimate/controlapi/service/usage/plan/PlanCaps.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/projections/PlanUsageRowProjection.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/repositories/UsageCounterRepository.java \
        services/control-api/src/main/java/ru/agimate/controlapi/database/repositories/UsageLogRepository.java \
        services/control-api/src/main/java/ru/agimate/controlapi/service/usage/plan/PlanTotalsService.java \
        services/control-api/src/test/java/ru/agimate/controlapi/service/usage/plan/PlanCapsTest.java \
        services/control-api/src/test/java/ru/agimate/controlapi/service/usage/plan/PlanTotalsServiceTest.java
git commit -m "feat: plan totals — both windows from whole buckets plus the journal tails of their bounds"
```

---

### Task 6: Обзор плана — `GET /manage/usage-plan/` и админский дубль

**Files:**
- Create: `.../controller/manage/dto/usage/plan/UsagePlanOverviewResponse.java`, `PlanRefResponse.java`, `UsageWindowResponse.java`, `UsageGroupResponse.java`, `UsagePurposeResponse.java`, `UsageToolResponse.java`
- Create: `.../service/usage/plan/UsagePlanViewService.java`
- Create: `.../controller/manage/ManageUsagePlanController.java`, `.../controller/manage/admin/ManageAdminUsagePlanController.java`
- Modify: `.../config/SecurityConfig.java` (`JWT_CHAIN_PATHS`)
- Test: `.../service/usage/plan/UsagePlanViewServiceTest.java`

**Interfaces:**
- Consumes: `UsagePlanService.definition(UUID)`, `PlanTotalsService.totals(UUID)`, `PlanCaps`
- Produces: `UsagePlanViewService.overview(UUID userId): UsagePlanOverviewResponse`; `ManageUsagePlanController.PATH = "/manage/usage-plan"`; `ManageAdminUsagePlanController.PATH = ManageAdminPaths.PREFIX + "/usage-plan"`

- [ ] **Step 1: Написать DTO по JSON из спеки**

```java
public record UsagePlanOverviewResponse(PlanRefResponse plan, List<UsageWindowResponse> windows) {}
public record PlanRefResponse(String code, String name, String source) {}
public record UsageWindowResponse(SlidingWindow window, LocalDateTime windowStart,
                                  BigDecimal limitPoints, BigDecimal usedPoints,
                                  BigDecimal remainingPoints, BigDecimal percentOfLimit,
                                  List<UsageGroupResponse> groups,
                                  List<UsagePurposeResponse> purposes,
                                  List<UsageToolResponse> tools) {}
public record UsageGroupResponse(UsageResource resource, BigDecimal points, BigDecimal capPoints,
                                 BigDecimal percentOfLimit, BigDecimal percentOfCap) {}
public record UsagePurposeResponse(LlmPurpose purpose, BigDecimal points, BigDecimal percentOfLimit,
                                   BigDecimal percentOfSpend, long calls,
                                   BigDecimal capPoints, BigDecimal percentOfCap) {}
public record UsageToolResponse(String connectorCode, String toolName, BigDecimal points,
                                BigDecimal percentOfLimit, BigDecimal percentOfSpend, long calls,
                                BigDecimal capPoints, BigDecimal percentOfCap) {}
```

- [ ] **Step 2: Написать падающий тест `UsagePlanViewServiceTest`**

```java
// «проценты считаются от лимита, от потребления и от потолка» — points 59, limit 250, used 90, cap 100 → 23.60 / 65.56 / 59.00
// «потолка нет — capPoints и percentOfCap null, а не ноль»
// «usedPoints = 0 — оба процента 0, деления на ноль нет»
// «перерасход — remainingPoints отрицателен, percentOfLimit больше 100»
// «строка без назначения попадает в purposes с purpose == null»
// «groups несёт потолок TOOL с суммой всех инструментов; потолок инструмента в groups не попадает»
// «windowStart = now минус длительность окна»
// «план не назначен — source FREE»
```

- [ ] **Step 3: Прогнать тест и увидеть падение**

Run: `cd services && ./gradlew :control-api:test --tests "*UsagePlanViewServiceTest"`
Expected: FAIL — классов нет.

- [ ] **Step 4: Реализовать `UsagePlanViewService`**

`@Service @RequiredArgsConstructor`. Для каждого окна:
- `limit = definition.limits().of(window)`, `used` — из `totals.windows()`;
- проценты — `BigDecimal.valueOf(100).multiply(points).divide(base, 2, RoundingMode.HALF_UP)`, при нулевом основании `0.00`.

Потолки ищутся только через `PlanCaps`, своей копии правила у сервиса нет:
- собственный потолок строки — потолок этого окна с `!isGroup(cap) && covers(cap, row.key())`;
- `groups` — потолки этого окна с `isGroup(cap)`; их `points` — `totals.points(window, key -> covers(cap, key))`.

`purposes` — строки `LLM`, `tools` — строки `TOOL` с именем инструмента. Строки с нулём очков в окне не попадают в массив, пустые массивы допустимы.

- [ ] **Step 5: Написать оба контроллера**

`ManageUsagePlanController`: `GET /` → `SuccessResponse.ok(viewService.overview(UUID.fromString(principal.id())))`.
`ManageAdminUsagePlanController`: `GET /{userId}/` → та же форма для указанного пользователя.

- [ ] **Step 6: Добавить путь в `JWT_CHAIN_PATHS`**

`ManageUsagePlanController.PATH + "/**",` рядом с `ManageUsageBreakdownController.PATH + "/**",`.

- [ ] **Step 7: Прогнать тесты**

Run: `cd services && ./gradlew :control-api:test --tests "*UsagePlanViewServiceTest" --tests "*ManagePathsSecurityTest" --tests "*ManageAdminSectionTest"`
Expected: PASS.

- [ ] **Step 8: Коммит**

```bash
git add services/control-api/src/main/java/ru/agimate/controlapi/controller/manage/dto/usage/plan \
        services/control-api/src/main/java/ru/agimate/controlapi/service/usage/plan/UsagePlanViewService.java \
        services/control-api/src/main/java/ru/agimate/controlapi/controller/manage/ManageUsagePlanController.java \
        services/control-api/src/main/java/ru/agimate/controlapi/controller/manage/admin/ManageAdminUsagePlanController.java \
        services/control-api/src/main/java/ru/agimate/controlapi/config/SecurityConfig.java \
        services/control-api/src/test/java/ru/agimate/controlapi/service/usage/plan/UsagePlanViewServiceTest.java
git commit -m "feat: usage plan overview — limits, spend, caps and both percentages per window"
```

---

### Task 7: `PlanQuotaEnforcer`, окно в отказе и `QuotaTexts`

**Files:**
- Create: `.../service/usage/plan/PlanQuotaEnforcer.java`, `.../service/usage/QuotaTexts.java`
- Modify: `.../service/llm/QuotaExceededException.java`, `.../service/usage/UsageQuotaEnforcer.java`, `.../connectors/internal/sessions/SessionsToolService.java`
- Test: `.../service/usage/plan/PlanQuotaEnforcerTest.java`, `.../connectors/internal/sessions/SessionsToolServiceTest.java` (создать)

**Interfaces:**
- Consumes: `UsagePlanService.definition(UUID)`, `PlanTotalsService.totals(UUID)`, `PlanCaps`, `SliceKey`
- Produces: `QuotaExceededException(String message, SlidingWindow window)` и `getWindow(): SlidingWindow` (у старого конструктора `null`); `PlanQuotaEnforcer.checkLlm(UUID userId, LlmPurpose purpose)`, `checkTool(UUID userId, String connectorCode, String toolName)`; `QuotaTexts.windowName(SlidingWindow)`, `purposeName(String)`, `toolName(String, String)`

- [ ] **Step 1: Написать падающий тест `PlanQuotaEnforcerTest`**

```java
// «общий лимит исчерпан в пятичасовом окне — отказ называет план и окно» — message содержит «Free» и «Пятичасовой», getWindow() == FIVE_HOURS
// «исчерпаны оба окна — отказ называет недельное»
// «used == limit — отказ, граница включительная»
// «исчерпан и общий лимит, и потолок — отказ про общий лимит»
// «потолок инструмента исчерпан, план нет — отказ, getWindow() == окну потолка»
// «потолок группы TOOL исчерпан — отказ на любой инструмент»
// «потолок инструмента не трогает другой инструмент»
// «LLM без потолка — проверяется только общий лимит»
// «план не назначен — действует free»
```

- [ ] **Step 2: Прогнать тест и увидеть падение**

Run: `cd services && ./gradlew :control-api:test --tests "*PlanQuotaEnforcerTest"`
Expected: FAIL — класса нет.

- [ ] **Step 3: Вынести тексты в `QuotaTexts` и переключить на него `UsageQuotaEnforcer`**

Сейчас `windowName` и `purposeName` — `private static` в `UsageQuotaEnforcer`. Второй enforcer не может их переиспользовать, а копия switch разошлась бы при первой правке текста. Поэтому оба метода переезжают в `QuotaTexts` как есть (`"Пятичасовой"`/`"Недельный"`, `"на модели для чата"` и т. д.), рядом добавляется `toolName(c, t)` → `«c.t»`, а `UsageQuotaEnforcer` начинает звать `QuotaTexts`. Тексты отказа квоты провайдера не меняются.

- [ ] **Step 4: Добавить `window` в `QuotaExceededException`**

```java
public QuotaExceededException(String message) { this(message, null); }
public QuotaExceededException(String message, SlidingWindow window) { super(message); this.window = window; }
```

- [ ] **Step 5: Реализовать `PlanQuotaEnforcer`**

`@Slf4j @Service @RequiredArgsConstructor @Transactional(readOnly = true, noRollbackFor = QuotaExceededException.class)`. `noRollbackFor` нужен по той же причине, что у `UsageQuotaEnforcer`: см. его javadoc.

Порядок проверки:
1. `definition(userId)` и `totals(userId)`.
2. Общий лимит: собрать окна, где `used >= limit`. Если исчерпаны оба, отказ называет `WEEK`, иначе — единственное окно. Текст: `"Недельный лимит плана «Free» исчерпан. Лимит освобождается по мере старения трат."`
3. Потолки вызова: ключ вызова — `SliceKey.llm(purpose)` или `SliceKey.tool(c, t)`, потолки — `caps.filter(cap -> PlanCaps.covers(cap, key))`. Сначала проверяется собственный уровень (`!isGroup`), потом групповой. На каждом уровне собираются исчерпанные окна (`totals.points(cap.window, k -> covers(cap, k)) >= cap.limitPoints`), и первый непустой уровень даёт отказ по дальнему окну. Текст: `"Пятичасовой лимит плана «Pro» на инструмент «web.web_search» исчерпан. Остальная часть плана доступна; лимит освобождается по мере старения трат."`; для назначения — `на модели для чата`, для группы — `на инструменты` / `на модели`.

- [ ] **Step 6: Написать падающий тест `SessionsToolServiceTest`**

`compact()` читает `ConnectorEnvHolder.current()`, а `set`/`clear` — package-private в `connectors.core`, поэтому из пакета `sessions` окружение не подставить. Тело выносится в package-private `Map<String, Object> compact(UUID sessionId)`, и тестируется оно. `@Tool`-метод остаётся тонкой обёрткой, которая берёт сессию из окружения.

```java
// «исчерпанный план пропускает компакцию без ошибки» — compactionService.maintain бросает QuotaExceededException → compact(sessionId) возвращает пустой Map
```

- [ ] **Step 7: Добавить `catch (QuotaExceededException e)` в `compact(UUID)`**

Он стоит перед общим `catch (Exception e)` и пишет `log.info("Session compaction skipped for {}: {}", sessionId, e.getMessage())`: исчерпанный план — ожидаемое состояние, а не сбой.

- [ ] **Step 8: Прогнать тесты**

Run: `cd services && ./gradlew :control-api:test --tests "*PlanQuotaEnforcerTest" --tests "*SessionsToolService*" --tests "*UsageQuotaEnforcerTest"`
Expected: PASS. `PlanQuotaEnforcer` пока никто не вызывает — его включает Task 8.

- [ ] **Step 9: Коммит**

```bash
git add services/control-api/src/main/java/ru/agimate/controlapi/service/usage/plan/PlanQuotaEnforcer.java \
        services/control-api/src/main/java/ru/agimate/controlapi/service/usage/QuotaTexts.java \
        services/control-api/src/main/java/ru/agimate/controlapi/service/usage/UsageQuotaEnforcer.java \
        services/control-api/src/main/java/ru/agimate/controlapi/service/llm/QuotaExceededException.java \
        services/control-api/src/main/java/ru/agimate/controlapi/connectors/internal/sessions/SessionsToolService.java \
        services/control-api/src/test/java/ru/agimate/controlapi/service/usage/plan/PlanQuotaEnforcerTest.java \
        services/control-api/src/test/java/ru/agimate/controlapi/connectors/internal/sessions/SessionsToolServiceTest.java
git commit -m "feat: plan quota enforcement — the general limit first, then the call's own caps"
```

---

### Task 8: Квоты только для провайдеров и включение проверки плана

Ресурсные квоты удаляются без переноса: потолок `TOOL` у `free` задан сидом Task 1, остальные потолки администратор заводит в планах заново. Удаление и включение плана — в одном коммите, чтобы не было промежутка без ограничений.

Выкатка обычная. Во время перекрытия старые поды не находят удалённых колонок `usage_quotas` и падают на проверке квоты провайдера, а их вставки без `payer` отклоняются. Раны, запущенные в этот момент, могут упасть, а часть списаний потеряется — это принято (Global Constraints).

**Files:**
- Create: `services/control-api/src/main/resources/db/changelog/updates/2026/12/08-03-usage-quotas-provider-only.xml`
- Delete: `.../controller/manage/admin/ManageAdminPurposeQuotaController.java`, `.../controller/manage/dto/usage/ReplacePurposeQuotasRequest.java`, `.../service/usage/PlatformLlmProviders.java`, `.../service/usage/QuotaScope.java`
- Modify: `.../service/usage/UsageQuotaService.java`, `UsageQuotaEnforcer.java`, `UsageTotalsService.java`, `.../database/entities/UsageQuota.java`, `.../database/repositories/UsageQuotaRepository.java`, `UsageCounterRepository.java`, `UsageLogRepository.java`, `.../controller/manage/admin/ManageAdminUsageQuotaController.java`, `.../controller/manage/dto/usage/CreateUsageQuotaRequest.java`, `UpdateUsageQuotaRequest.java`, `UsageQuotaResponse.java`, `.../service/llm/LlmCredentialsResolver.java`, `.../service/llm/LlmUsageQueryService.java`, `.../connectors/core/execution/ToolUsageGate.java`
- Test: `UsageQuotaEnforcerTest`, `UsageQuotaServiceTest`, `UsageTotalsServiceTest`, `ToolUsageGateTest`, `LlmCredentialsResolverTest`, `ManageAdminUsageQuotaControllerTest`, `AgentContextGrpcServiceTest` (импортирует `QuotaScope.ProviderScope`)

**Interfaces:**
- Consumes: `PlanQuotaEnforcer.checkLlm/checkTool`, `QuotaExceededException.getWindow()`
- Produces: `UsageQuotaEnforcer.check(UUID providerId, UUID userId)`; `UsageQuotaService.list(UUID providerId)`, `create(UUID providerId, SlidingWindow window, long limitAmount)`, `updateLimit(UUID, long)`, `delete(UUID)`, `quota(UUID)`; `UsageTotalsService.totals(UUID providerId, UUID userId, SlidingWindow)`

- [ ] **Step 1: Написать changelog `08-03-usage-quotas-provider-only.xml`**

Один changeSet. Имена констрейнтов сверены с `05-02` и `06-01`.

```sql
DELETE FROM usage_quotas WHERE provider_id IS NULL;

ALTER TABLE usage_quotas DROP CONSTRAINT chk_usage_quotas_shape;
ALTER TABLE usage_quotas DROP CONSTRAINT uq_usage_quotas_key;
ALTER TABLE usage_quotas
    DROP COLUMN resource, DROP COLUMN model_purpose,
    DROP COLUMN connector_code, DROP COLUMN tool_name;
ALTER TABLE usage_quotas ALTER COLUMN provider_id SET NOT NULL;
ALTER TABLE usage_quotas
    ADD CONSTRAINT uq_usage_quotas_key UNIQUE (provider_id, window_kind);
```

Check формы не пересоздаётся: после удаления колонок от него остаётся только `provider_id IS NOT NULL`, а это уже обеспечивает `NOT NULL`.

- [ ] **Step 2: Сузить `UsageQuota` и репозиторий**

Из сущности удаляются четыре поля разреза; у `providerId` — `nullable = false`. Ключ больше не `NULLS NOT DISTINCT`, значит, выразим в JPA и дублируется: `@Table(name = "usage_quotas", uniqueConstraints = @UniqueConstraint(name = "uq_usage_quotas_key", columnNames = {"provider_id", "window_kind"}))`. Из `UsageQuotaRepository` удаляются `findAllByResourceAndModelPurpose`, `findAllByResourceAndConnectorCodeAndToolName`, `findAllByResourceIsNotNull`; `findAllByProviderId` остаётся.

- [ ] **Step 3: Удалить `QuotaScope` и `PlatformLlmProviders`, сузить сервисы квот**

- `UsageQuotaEnforcer.check(UUID providerId, UUID userId)`: читает `usageQuotaService.list(providerId)` и `totalsService.totals(providerId, userId, window)`; текст отказа прежний, окно уходит в новый конструктор исключения.
- `UsageTotalsService`: остаются `totals(UUID providerId, UUID userId, SlidingWindow)` и `totalsByProvider(...)`. Удаляются ветви `LlmScope`/`ToolScope`, поле `platformLlmProviders`, а из репозиториев — `sumByLlmPurpose`/`sumByTool` и их аналоги для хвоста.
- `UsageQuotaService`: удаляются `replace`, `deleteAll(LlmScope)`, `listResourceQuotas`, оба `scopeOf`; остаются `list(UUID providerId)` и `create(UUID providerId, SlidingWindow, long)`, дубликат ловится по `uq_usage_quotas_key`.

- [ ] **Step 4: Переписать тесты квот**

`UsageQuotaServiceTest`, `UsageQuotaEnforcerTest`, `UsageTotalsServiceTest` переписываются под провайдера, без `@Nested`-ветвей ресурсов. `UsageQuotaEnforcerTest` дополнительно проверяет, что `getWindow()` заполнен.

- [ ] **Step 5: Включить план в `LlmCredentialsResolver`**

- В `resolveFor` вместо `quotaEnforcer.check(new LlmScope(purpose), userId)` — `planEnforcer.checkLlm(userId, purpose)`, по-прежнему только при `agent.getLlmSource() == LlmSource.PLATFORM`.
- В `firstEligible` — `quotaEnforcer.check(provider.getId(), userId)`.
- Обновить javadoc `@throws`.

Тесты в `LlmCredentialsResolverTest`:
- «агент на своих ключах план не проверяет» — `verify(planEnforcer, never()).checkLlm(any(), any())`;
- «агент на платформе проверяет план до цепочки»;
- «исчерпанный план — отказ всему вызову, к следующему провайдеру не переходит».

- [ ] **Step 6: Включить план в `ToolUsageGate`**

`planEnforcer.checkTool(toolCallLog.getUserId(), connectorCode, toolName)` вместо `quotaEnforcer.check(new ToolScope(...))`. Английский отказ собирается одним методом `private static String refusal(SlidingWindow window)`:

```java
"Tool call not allowed: the usage limit for this tool is exhausted"
    + (window == null ? "" : " in the " + (window == SlidingWindow.WEEK ? "weekly" : "five-hour") + " window")
    + ". It frees up as older usage ages out."
```

Константа `REFUSAL` заменяется этим методом. Русский текст исключения остаётся в логе, агенту уходит только английский.

Тесты в `ToolUsageGateTest`: «тарифицированный инструмент проверяется планом», «бесплатный — не проверяется», «отказ называет окно».

- [ ] **Step 7: Сузить админский API квот**

`ManageAdminUsageQuotaController`: остаются `?providerId=` и CRUD по `quotaId`; параметры `resource`/`modelPurpose`/`connectorCode`/`toolName` удаляются. `CreateUsageQuotaRequest` — `providerId`, `window`, `limitAmount`; `UsageQuotaResponse` — без полей разреза. `ManageAdminPurposeQuotaController` и `ReplacePurposeQuotasRequest` удаляются.

- [ ] **Step 8: Прогнать полную сборку**

Run: `cd services && ./gradlew build`
Expected: `BUILD SUCCESSFUL`; `grep -rn "QuotaScope\|PlatformLlmProviders" services/control-api/src` ничего не находит.

- [ ] **Step 9: Коммит**

```bash
git add -A services/control-api/src/main/java services/control-api/src/test/java \
        services/control-api/src/main/resources/db/changelog/updates/2026/12/08-03-usage-quotas-provider-only.xml
git commit -m "feat: usage quotas — provider-only, resource limits are the plan's caps"
```

---

### Task 9: Документация

**Files:**
- Modify: `docs/decisions/usage-accounting.md`, `docs/services/control-api.md`, `docs/roadmap.md`, `docs/README.md`, `docs/decisions/usage-plans.md`

- [ ] **Step 1: `docs/decisions/usage-accounting.md`** — `usage_quotas` остаётся только кошельком провайдера; ресурсные лимиты и потолки живут в планах (ссылка на `usage-plans.md`). Описать `payer`: кто выводит, кто читает, и что строки до выкатки помечены `USER`.
- [ ] **Step 2: `docs/services/control-api.md`** — новые пути `GET /manage/usage-plan/`, `GET /manage/admin/usage-plan/{userId}/`, CRUD `/manage/admin/usage-plans/` с назначениями; `/manage/admin/usage-quota/` сужен до провайдеров, эндпойнт квот назначений удалён.
- [ ] **Step 3: `docs/roadmap.md` и таблица решений в `docs/README.md`** — что выкачено и что осталось (экран на фронте, переход админки с квот назначений на планы); запись `usage-plans.md` в таблице.
- [ ] **Step 4: `docs/decisions/usage-plans.md`** — `status: partial` с датой выпуска; пункты `## План` отметить, кроме экрана.
- [ ] **Step 5: Коммит**

```bash
git add docs/decisions/usage-accounting.md docs/decisions/usage-plans.md docs/services/control-api.md \
        docs/roadmap.md docs/README.md
git commit -m "docs: usage plans — quotas are provider-only, plans own the resource limits"
```

---

## Что вне этого плана

- **Экран** (кольца, полоски, засечки потолков) — фронтенд, отдельный репозиторий; API-форма из спеки отдаётся целиком.
- **Числа `free`** — продукт утверждает их до выкатки: миграция Task 1 применяется один раз, и с этого момента все пользователи без назначения ограничены `free`.
- **Админский фронт** переходит с квот назначений на `/manage/admin/usage-plans/` одновременно с выкаткой: старые эндпойнты удаляются.
- **Экран понижения плана и история назначений** сознательно не делаются (спека, «Ограничения и риски»).
