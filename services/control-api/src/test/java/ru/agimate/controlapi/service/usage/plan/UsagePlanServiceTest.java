package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.entities.UserPlanChange;
import ru.agimate.controlapi.database.entities.UserUsagePlan;
import ru.agimate.controlapi.database.enums.PlanChangeCause;
import ru.agimate.controlapi.database.enums.PlanSource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.projections.PlanAssignmentCountProjection;
import ru.agimate.controlapi.database.repositories.UsagePlanLimitRepository;
import ru.agimate.controlapi.database.repositories.UsagePlanRepository;
import ru.agimate.controlapi.database.repositories.UserPlanChangeRepository;
import ru.agimate.controlapi.database.repositories.UserUsagePlanRepository;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanCapSpec;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanCreate;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanDefinition;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanUpdate;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanView;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsagePlanService: валидация, CRUD и назначения")
class UsagePlanServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 10, 0);
    private static final UUID FREE_ID = UUID.randomUUID();
    private static final UUID PRO_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID OPERATOR_ID = UUID.randomUUID();

    @Mock
    private UsagePlanRepository planRepository;
    @Mock
    private UsagePlanLimitRepository limitRepository;
    @Mock
    private UserUsagePlanRepository userPlanRepository;
    @Mock
    private UserPlanChangeRepository changeRepository;

    private UsagePlanService service;

    @BeforeEach
    void setUp() {
        service = new UsagePlanService(planRepository, limitRepository, userPlanRepository,
                changeRepository, Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    @Test
    @DisplayName("создание сохраняет план, две строки общих лимитов и потолки")
    void createsWholeSet() {
        when(planRepository.save(any(UsagePlan.class))).thenAnswer(invocation -> {
            UsagePlan saved = invocation.getArgument(0);
            saved.setId(PRO_ID);
            return saved;
        });
        when(limitRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        PlanView view = service.create(new PlanCreate("pro", "Pro", limits("250", "5000"),
                List.of(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("1500"),
                        UsageResource.TOOL, null, "web", "web_search")), null));

        assertEquals(PRO_ID, view.plan().getId());
        assertEquals("pro", view.plan().getCode());
        assertEquals("Pro", view.plan().getName());
        assertFalse(view.plan().isSystem());
        assertEquals(limits("250", "5000"), view.limits());
        assertEquals(0L, view.assignments());
        assertEquals(1, view.caps().size());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UsagePlanLimit>> rows = ArgumentCaptor.forClass(List.class);
        verify(limitRepository).saveAll(rows.capture());
        assertEquals(3, rows.getValue().size());
        assertEquals(List.of(UsageWindowKind.FIVE_HOURS, UsageWindowKind.WEEK),
                rows.getValue().subList(0, 2).stream().map(UsagePlanLimit::getWindow).toList());
        rows.getValue().subList(0, 2).forEach(row -> {
            assertEquals(PRO_ID, row.getPlanId());
            assertNull(row.getResource());
        });
        UsagePlanLimit cap = rows.getValue().get(2);
        assertEquals(UsageWindowKind.WEEK, cap.getWindow());
        assertEquals(UsageResource.TOOL, cap.getResource());
        assertEquals("web", cap.getConnectorCode());
        assertEquals("web_search", cap.getToolName());
    }

    private static PlanLimits limits(String fiveHours, String week) {
        return new PlanLimits(new BigDecimal(fiveHours), new BigDecimal(week));
    }

    private static UsagePlan plan(UUID id, String code, String name, boolean system) {
        return UsagePlan.builder().id(id).code(code).name(name).isSystem(system).build();
    }

    private static UsagePlanLimit windowLimit(UUID planId, UsageWindowKind window, String points) {
        return UsagePlanLimit.builder()
                .planId(planId).window(window).limitPoints(new BigDecimal(points)).build();
    }

    private static UsagePlanLimit cap(UUID planId, UsageWindowKind window, String points,
                                      UsageResource resource, String modelPurpose,
                                      String connectorCode, String toolName) {
        return UsagePlanLimit.builder()
                .planId(planId).window(window).limitPoints(new BigDecimal(points))
                .resource(resource).modelPurpose(modelPurpose)
                .connectorCode(connectorCode).toolName(toolName).build();
    }

    @Nested
    @DisplayName("Валидация плана")
    class Validation {

        @Test
        @DisplayName("план без одного окна — 400")
        void missingWindowRejected() {
            BadRequestStatusException error = assertThrows(BadRequestStatusException.class,
                    () -> service.create(new PlanCreate("pro", "Pro",
                            new PlanLimits(new BigDecimal("5"), null), List.of(), null)));

            assertEquals("Both window limits are required", error.getMessage());
            verifyNoInteractions(planRepository, limitRepository, userPlanRepository);
        }

        @Test
        @DisplayName("потолок больше лимита своего окна — 400")
        void capAboveWindowLimitRejected() {
            BadRequestStatusException error = assertThrows(BadRequestStatusException.class,
                    () -> service.create(new PlanCreate("pro", "Pro", limits("5", "100"),
                            List.of(new PlanCapSpec(UsageWindowKind.FIVE_HOURS, new BigDecimal("6"),
                                    UsageResource.TOOL, null, null, null)), null)));

            assertEquals("Cap exceeds the limit of its window", error.getMessage());
        }

        @Test
        @DisplayName("два потолка на один разрез и окно — 400")
        void duplicateCapRejected() {
            PlanCapSpec toolCap = new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                    UsageResource.TOOL, null, null, null);

            assertThrows(BadRequestStatusException.class, () -> service.create(
                    new PlanCreate("pro", "Pro", limits("5", "100"), List.of(toolCap, toolCap),
                            null)));
        }

        @Test
        @DisplayName("нулевой или отрицательный лимит — 400")
        void nonPositiveLimitRejected() {
            assertThrows(BadRequestStatusException.class, () -> service.create(
                    new PlanCreate("pro", "Pro", limits("0", "100"), List.of(), null)));
            assertThrows(BadRequestStatusException.class, () -> service.create(
                    new PlanCreate("pro", "Pro", limits("5", "-1"), List.of(), null)));
        }

        @Test
        @DisplayName("код плана не по шаблону — 400")
        void malformedCodeRejected() {
            assertThrows(BadRequestStatusException.class, () -> service.create(
                    new PlanCreate("Pro", "Pro", limits("5", "100"), List.of(), null)));
        }

        @Test
        @DisplayName("отсутствующие лимиты окон — 400")
        void missingLimitsRejected() {
            BadRequestStatusException error = assertThrows(BadRequestStatusException.class,
                    () -> service.create(new PlanCreate("pro", "Pro", null, List.of(), null)));

            assertEquals("Both window limits are required", error.getMessage());
            verifyNoInteractions(planRepository, limitRepository, userPlanRepository);
        }

        @Test
        @DisplayName("пустой элемент в списке потолков — 400")
        void nullCapRejected() {
            BadRequestStatusException error = assertThrows(BadRequestStatusException.class,
                    () -> service.create(new PlanCreate("pro", "Pro", limits("5", "100"),
                            Arrays.asList((PlanCapSpec) null), null)));

            assertEquals("A cap entry is required", error.getMessage());
        }

        @Test
        @DisplayName("потолок без окна — 400")
        void capWithoutWindowRejected() {
            assertRejected(new PlanCapSpec(null, new BigDecimal("10"), UsageResource.LLM,
                    "CHAT", null, null), "A cap window is required");
        }

        @Test
        @DisplayName("потолок без ресурса — 400")
        void capWithoutResourceRejected() {
            assertRejected(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"), null,
                    null, null, null), "A cap resource is required");
        }

        @Test
        @DisplayName("LLM-потолок с коннектором или инструментом — 400")
        void llmCapWithToolSliceRejected() {
            assertRejected(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                    UsageResource.LLM, "CHAT", "web", null),
                    "An LLM cap cannot name a connector or a tool");
            assertRejected(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                    UsageResource.LLM, "CHAT", null, "web_search"),
                    "An LLM cap cannot name a connector or a tool");
        }

        @Test
        @DisplayName("TOOL-потолок с назначением модели — 400")
        void toolCapWithModelPurposeRejected() {
            assertRejected(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                    UsageResource.TOOL, "CHAT", null, null),
                    "A tool cap cannot name a model purpose");
        }

        @Test
        @DisplayName("TOOL-потолок только с коннектором или только с инструментом — 400")
        void toolCapWithHalfSliceRejected() {
            assertRejected(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                    UsageResource.TOOL, null, "web", null),
                    "A tool cap must name both a connector and a tool, or neither");
            assertRejected(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                    UsageResource.TOOL, null, null, "web_search"),
                    "A tool cap must name both a connector and a tool, or neither");
        }

        @Test
        @DisplayName("пустое имя разреза — 400")
        void blankCapNamesRejected() {
            assertRejected(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                    UsageResource.LLM, " ", null, null), "Cap names must not be blank");
            assertRejected(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                    UsageResource.TOOL, null, "", "web_search"),
                    "Cap names must not be blank");
            assertRejected(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                    UsageResource.TOOL, null, "web", "  "),
                    "Cap names must not be blank");
        }

        @Test
        @DisplayName("один разрез с потолками в двух разных окнах допустим")
        void sameSliceInTwoWindowsAllowed() {
            when(planRepository.save(any(UsagePlan.class))).thenAnswer(invocation -> {
                UsagePlan saved = invocation.getArgument(0);
                saved.setId(PRO_ID);
                return saved;
            });
            when(limitRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

            PlanView view = service.create(new PlanCreate("pro", "Pro", limits("50", "100"),
                    List.of(new PlanCapSpec(UsageWindowKind.FIVE_HOURS, new BigDecimal("10"),
                                    UsageResource.LLM, "CHAT", null, null),
                            new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("10"),
                                    UsageResource.LLM, "CHAT", null, null)), null));

            assertEquals(2, view.caps().size());
        }

        private void assertRejected(PlanCapSpec cap, String message) {
            BadRequestStatusException error = assertThrows(BadRequestStatusException.class,
                    () -> service.create(new PlanCreate("pro", "Pro", limits("5", "100"),
                            List.of(cap), null)));

            assertEquals(message, error.getMessage());
        }

        @Test
        @DisplayName("код уже занят — 409")
        void takenCodeConflicts() {
            when(planRepository.existsByCode("pro")).thenReturn(true);

            assertThrows(ConflictStatusException.class, () -> service.create(
                    new PlanCreate("pro", "Pro", limits("5", "100"), List.of(), null)));
        }
    }

    @Nested
    @DisplayName("Порог неактивности")
    class Inactivity {

        @Test
        @DisplayName("порог неактивности сохраняется в плане")
        void storesInactivityDays() {
            when(planRepository.save(any(UsagePlan.class))).thenAnswer(inv -> {
                UsagePlan saved = inv.getArgument(0);
                saved.setId(PRO_ID);
                return saved;
            });
            when(limitRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

            PlanView view = service.create(new PlanCreate("pro", "Pro", limits("5", "100"),
                    List.of(), 30));

            assertEquals(30, view.plan().getInactivityDays());
        }

        @Test
        @DisplayName("обновление плана заменяет порог, в том числе на null")
        void updateReplacesInactivityDays() {
            UsagePlan plan = UsagePlan.builder().id(PRO_ID).code("pro").name("Pro")
                    .inactivityDays(30).build();
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.of(plan));
            when(limitRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

            PlanView view = service.update(PRO_ID,
                    new PlanUpdate("Pro", limits("5", "100"), List.of(), null, null));

            assertNull(view.plan().getInactivityDays());
        }

        @Test
        @DisplayName("неположительный порог — 400")
        void rejectsNonPositiveInactivityDays() {
            BadRequestStatusException error = assertThrows(BadRequestStatusException.class,
                    () -> service.create(new PlanCreate("pro", "Pro", limits("5", "100"),
                            List.of(), 0)));

            assertEquals("Inactivity days must be positive", error.getMessage());
            verifyNoInteractions(planRepository, limitRepository, userPlanRepository);
        }
    }

    @Nested
    @DisplayName("Удаление и назначение")
    class Lifecycle {

        @Test
        @DisplayName("системный план удалить нельзя — 400")
        void systemPlanCannotBeDeleted() {
            when(planRepository.findById(FREE_ID)).thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));

            BadRequestStatusException error = assertThrows(BadRequestStatusException.class,
                    () -> service.delete(FREE_ID));

            assertEquals("A system plan cannot be deleted", error.getMessage());
            verify(planRepository, never()).delete(any());
            verifyNoInteractions(userPlanRepository);
        }

        @Test
        @DisplayName("план с назначениями удалить нельзя — 409")
        void assignedPlanCannotBeDeleted() {
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(userPlanRepository.countByPlanId(PRO_ID)).thenReturn(2L);

            ConflictStatusException error = assertThrows(ConflictStatusException.class,
                    () -> service.delete(PRO_ID));

            assertEquals("The plan is assigned to users", error.getMessage());
            verify(planRepository, never()).delete(any());
        }

        @Test
        @DisplayName("план без назначений удаляется")
        void unassignedPlanIsDeleted() {
            UsagePlan pro = plan(PRO_ID, "pro", "Pro", false);
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.of(pro));
            when(userPlanRepository.countByPlanId(PRO_ID)).thenReturn(0L);

            service.delete(PRO_ID);

            verify(planRepository).delete(pro);
        }

        @Test
        @DisplayName("обновление отключает план, а null в enabled оставляет как было")
        void updateTogglesEnabled() {
            UsagePlan pro = plan(PRO_ID, "pro", "Pro", false);
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.of(pro));
            when(planRepository.save(pro)).thenReturn(pro);
            when(limitRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

            service.update(PRO_ID, new PlanUpdate("Pro", limits("250", "5000"), List.of(), null,
                    false));
            assertFalse(pro.isEnabled());

            service.update(PRO_ID, new PlanUpdate("Pro", limits("250", "5000"), List.of(), null,
                    null));
            assertFalse(pro.isEnabled());
        }

        @Test
        @DisplayName("системный план отключить нельзя — 400")
        void systemPlanCannotBeDisabled() {
            UsagePlan free = plan(FREE_ID, "free", "Free", true);
            when(planRepository.findById(FREE_ID)).thenReturn(Optional.of(free));

            BadRequestStatusException error = assertThrows(BadRequestStatusException.class,
                    () -> service.update(FREE_ID,
                            new PlanUpdate("Free", limits("5", "100"), List.of(), null, false)));

            assertEquals("The system plan cannot be disabled", error.getMessage());
            verify(planRepository, never()).save(any());
        }

        @Test
        @DisplayName("изменение заменяет лимиты и потолки целиком, код не меняется")
        void updateReplacesTheWholeSet() {
            UsagePlan pro = plan(PRO_ID, "pro", "Pro", false);
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.of(pro));
            when(planRepository.save(pro)).thenReturn(pro);
            when(limitRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
            when(userPlanRepository.countByPlanId(PRO_ID)).thenReturn(3L);

            PlanView view = service.update(PRO_ID, new PlanUpdate("Pro Plus", limits("250", "5000"),
                    List.of(new PlanCapSpec(UsageWindowKind.WEEK, new BigDecimal("1500"),
                            UsageResource.TOOL, null, null, null)), null, null));

            InOrder order = inOrder(limitRepository);
            order.verify(limitRepository).deleteAllByPlanId(PRO_ID);
            order.verify(limitRepository).saveAll(any());
            assertEquals("Pro Plus", pro.getName());
            assertEquals("pro", pro.getCode());
            assertFalse(pro.isSystem());
            assertEquals(3L, view.assignments());
            assertEquals(1, view.caps().size());

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<UsagePlanLimit>> rows = ArgumentCaptor.forClass(List.class);
            verify(limitRepository).saveAll(rows.capture());
            assertEquals(3, rows.getValue().size());
        }

        @Test
        @DisplayName("назначение заменяет прежнее, а не заводит второе")
        void assignmentReplacesThePreviousRow() {
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            UserUsagePlan existing = UserUsagePlan.builder()
                    .userId(USER_ID).planId(FREE_ID).assignedAt(NOW.minusDays(1)).build();
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(existing));

            service.assign(USER_ID, PRO_ID, OPERATOR_ID);

            ArgumentCaptor<UserUsagePlan> saved = ArgumentCaptor.forClass(UserUsagePlan.class);
            verify(userPlanRepository, times(1)).save(saved.capture());
            assertSame(existing, saved.getValue());
            assertEquals(PRO_ID, existing.getPlanId());
            assertEquals(OPERATOR_ID, existing.getAssignedBy());
            assertEquals(NOW, existing.getAssignedAt());
            verify(userPlanRepository, never()).delete(any());
        }

        @Test
        @DisplayName("назначение без прежней строки вставляет её с текущим временем")
        void assignmentInsertsMissingRow() {
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());
            when(planRepository.findByCode("free"))
                    .thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));

            service.assign(USER_ID, PRO_ID, OPERATOR_ID);

            ArgumentCaptor<UserUsagePlan> saved = ArgumentCaptor.forClass(UserUsagePlan.class);
            verify(userPlanRepository).save(saved.capture());
            assertEquals(USER_ID, saved.getValue().getUserId());
            assertEquals(PRO_ID, saved.getValue().getPlanId());
            assertEquals(OPERATOR_ID, saved.getValue().getAssignedBy());
            assertEquals(NOW, saved.getValue().getAssignedAt());
        }

        @Test
        @DisplayName("назначение несуществующего плана — 404")
        void assignmentOfMissingPlanFails() {
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class,
                    () -> service.assign(USER_ID, PRO_ID, OPERATOR_ID));
            verifyNoInteractions(userPlanRepository);
        }

        @Test
        @DisplayName("снятие назначения уводит пользователя на free")
        void unassignFallsBackToFree() {
            UserUsagePlan existing = UserUsagePlan.builder()
                    .userId(USER_ID).planId(PRO_ID).assignedAt(NOW.minusDays(1)).build();
            when(userPlanRepository.findByUserId(USER_ID))
                    .thenReturn(Optional.of(existing), Optional.empty());
            when(planRepository.findByCode("free")).thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));
            when(limitRepository.findAllByPlanId(FREE_ID)).thenReturn(List.of(
                    windowLimit(FREE_ID, UsageWindowKind.FIVE_HOURS, "5"),
                    windowLimit(FREE_ID, UsageWindowKind.WEEK, "100")));

            service.unassign(USER_ID, OPERATOR_ID);

            verify(userPlanRepository).delete(existing);
            PlanDefinition definition = service.definition(USER_ID);
            assertFalse(definition.assigned());
            assertEquals("free", definition.plan().getCode());
        }

        @Test
        @DisplayName("план, упомянутый в истории смен, удалить нельзя — 409")
        void planInHistoryCannotBeDeleted() {
            when(planRepository.findById(PRO_ID))
                    .thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(userPlanRepository.countByPlanId(PRO_ID)).thenReturn(0L);
            when(changeRepository.existsByPlanId(PRO_ID)).thenReturn(true);

            ConflictStatusException error = assertThrows(ConflictStatusException.class,
                    () -> service.delete(PRO_ID));

            assertEquals("The plan is referenced by plan change history", error.getMessage());
            verify(planRepository, never()).delete(any());
        }

        @Test
        @DisplayName("админское назначение пишет строку истории from=free to=plan")
        void adminAssignWritesHistory() {
            when(planRepository.findById(PRO_ID))
                    .thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());
            when(planRepository.findByCode("free"))
                    .thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));

            service.assign(USER_ID, PRO_ID, OPERATOR_ID);

            ArgumentCaptor<UserPlanChange> change = ArgumentCaptor.forClass(UserPlanChange.class);
            verify(changeRepository).save(change.capture());
            assertEquals(USER_ID, change.getValue().getUserId());
            assertEquals(FREE_ID, change.getValue().getFromPlanId());
            assertEquals(PRO_ID, change.getValue().getToPlanId());
            assertEquals(PlanChangeCause.ADMIN_ASSIGN, change.getValue().getCause());
            assertEquals(OPERATOR_ID, change.getValue().getActorId());
            assertNull(change.getValue().getExpiresAt());
            assertEquals(NOW, change.getValue().getChangedAt());
        }

        @Test
        @DisplayName("назначение того же активного плана историю не пишет")
        void sameActivePlanWritesNoHistory() {
            when(planRepository.findById(PRO_ID))
                    .thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(UserUsagePlan.builder()
                    .userId(USER_ID).planId(PRO_ID).assignedAt(NOW.minusDays(1)).build()));

            service.assign(USER_ID, PRO_ID, OPERATOR_ID);

            verifyNoInteractions(changeRepository);
        }

        @Test
        @DisplayName("подарочное назначение ставит источник GIFT и срок")
        void giftAssignSetsSourceAndExpiry() {
            when(planRepository.findById(PRO_ID))
                    .thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());
            when(planRepository.findByCode("free"))
                    .thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));
            LocalDateTime expiresAt = NOW.plusDays(30);

            service.assignGift(USER_ID, PRO_ID, NOW, expiresAt);

            ArgumentCaptor<UserUsagePlan> saved = ArgumentCaptor.forClass(UserUsagePlan.class);
            verify(userPlanRepository).save(saved.capture());
            assertEquals(PlanSource.GIFT, saved.getValue().getSource());
            assertEquals(expiresAt, saved.getValue().getExpiresAt());
            assertEquals(NOW, saved.getValue().getAssignedAt());
            assertNull(saved.getValue().getAssignedBy());
            ArgumentCaptor<UserPlanChange> change = ArgumentCaptor.forClass(UserPlanChange.class);
            verify(changeRepository).saveAndFlush(change.capture());
            assertEquals(PlanChangeCause.GIFT_GRANT, change.getValue().getCause());
            assertNull(change.getValue().getActorId());
            assertEquals(expiresAt, change.getValue().getExpiresAt());
            assertEquals(NOW, change.getValue().getChangedAt());
        }

        @Test
        @DisplayName("админское назначение поверх истёкшего подарка сбрасывает срок и источник")
        void adminAssignOverExpiredGiftClearsExpiryAndSource() {
            when(planRepository.findById(PRO_ID))
                    .thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(UserUsagePlan.builder()
                    .userId(USER_ID).planId(FREE_ID).assignedAt(NOW.minusDays(31))
                    .assignedBy(OPERATOR_ID).expiresAt(NOW.minusDays(1)).source(PlanSource.GIFT).build()));
            when(planRepository.findByCode("free"))
                    .thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));

            service.assign(USER_ID, PRO_ID, OPERATOR_ID);

            ArgumentCaptor<UserUsagePlan> saved = ArgumentCaptor.forClass(UserUsagePlan.class);
            verify(userPlanRepository).save(saved.capture());
            assertEquals(PlanSource.ADMIN, saved.getValue().getSource());
            assertNull(saved.getValue().getExpiresAt());
            assertEquals(OPERATOR_ID, saved.getValue().getAssignedBy());
        }

        @Test
        @DisplayName("подарок поверх истёкшего админского назначения сбрасывает assignedBy")
        void giftOverExpiredAdminAssignmentClearsActor() {
            when(planRepository.findById(PRO_ID))
                    .thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(UserUsagePlan.builder()
                    .userId(USER_ID).planId(FREE_ID).assignedAt(NOW.minusDays(31))
                    .assignedBy(OPERATOR_ID).expiresAt(NOW.minusDays(1)).source(PlanSource.ADMIN).build()));
            when(planRepository.findByCode("free"))
                    .thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));

            service.assignGift(USER_ID, PRO_ID, NOW, NOW.plusDays(30));

            ArgumentCaptor<UserUsagePlan> saved = ArgumentCaptor.forClass(UserUsagePlan.class);
            verify(userPlanRepository).save(saved.capture());
            assertEquals(PlanSource.GIFT, saved.getValue().getSource());
            assertNull(saved.getValue().getAssignedBy());
            assertEquals(NOW.plusDays(30), saved.getValue().getExpiresAt());
        }

        @Test
        @DisplayName("снятие действующего плана пишет историю в free с актором")
        void unassignWritesHistory() {
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(UserUsagePlan.builder()
                    .userId(USER_ID).planId(PRO_ID).assignedAt(NOW.minusDays(1)).build()));
            when(planRepository.findByCode("free"))
                    .thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));

            service.unassign(USER_ID, OPERATOR_ID);

            ArgumentCaptor<UserPlanChange> change = ArgumentCaptor.forClass(UserPlanChange.class);
            verify(changeRepository).save(change.capture());
            assertEquals(PRO_ID, change.getValue().getFromPlanId());
            assertEquals(FREE_ID, change.getValue().getToPlanId());
            assertEquals(PlanChangeCause.ADMIN_UNASSIGN, change.getValue().getCause());
            assertEquals(OPERATOR_ID, change.getValue().getActorId());
        }

        @Test
        @DisplayName("снятие истёкшего назначения историю не пишет")
        void unassignExpiredWritesNoHistory() {
            UserUsagePlan expired = UserUsagePlan.builder()
                    .userId(USER_ID).planId(PRO_ID).assignedAt(NOW.minusDays(31))
                    .expiresAt(NOW).source(PlanSource.GIFT).build();
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(expired));

            service.unassign(USER_ID, OPERATOR_ID);

            verify(userPlanRepository).delete(expired);
            verifyNoInteractions(changeRepository);
        }

        @Test
        @DisplayName("снятие явного назначения free историю не пишет")
        void unassignExplicitFreeWritesNoHistory() {
            UserUsagePlan freeRow = UserUsagePlan.builder()
                    .userId(USER_ID).planId(FREE_ID).assignedAt(NOW.minusDays(1)).build();
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(freeRow));
            when(planRepository.findByCode("free"))
                    .thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));

            service.unassign(USER_ID, OPERATOR_ID);

            verify(userPlanRepository).delete(freeRow);
            verifyNoInteractions(changeRepository);
        }

        @Test
        @DisplayName("список читает лимиты и назначения всех планов по одному запросу")
        void listReadsAllLimitsAndCountsInOneQuery() {
            when(planRepository.findAll(Sort.by("code"))).thenReturn(List.of(
                    plan(FREE_ID, "free", "Free", true), plan(PRO_ID, "pro", "Pro", false)));
            when(limitRepository.findAllByPlanIdIn(any())).thenReturn(List.of(
                    windowLimit(FREE_ID, UsageWindowKind.FIVE_HOURS, "5"),
                    windowLimit(FREE_ID, UsageWindowKind.WEEK, "100"),
                    cap(FREE_ID, UsageWindowKind.WEEK, "40", UsageResource.TOOL, null, null, null),
                    windowLimit(PRO_ID, UsageWindowKind.FIVE_HOURS, "250"),
                    windowLimit(PRO_ID, UsageWindowKind.WEEK, "5000")));
            PlanAssignmentCountProjection proCount = count(PRO_ID, 7L);
            when(userPlanRepository.countByPlanIdIn(any())).thenReturn(List.of(proCount));

            List<PlanView> views = service.list();

            assertEquals(2, views.size());
            assertEquals(limits("5", "100"), views.get(0).limits());
            assertEquals(1, views.get(0).caps().size());
            assertEquals(0L, views.get(0).assignments());
            assertEquals(limits("250", "5000"), views.get(1).limits());
            assertTrue(views.get(1).caps().isEmpty());
            assertEquals(7L, views.get(1).assignments());

            @SuppressWarnings("unchecked")
            ArgumentCaptor<Collection<UUID>> planIds = ArgumentCaptor.forClass(Collection.class);
            verify(limitRepository, times(1)).findAllByPlanIdIn(planIds.capture());
            assertEquals(Set.of(FREE_ID, PRO_ID), Set.copyOf(planIds.getValue()));
            verify(userPlanRepository, times(1)).countByPlanIdIn(any());
            verify(userPlanRepository, never()).countByPlanId(any());
        }

        @Test
        @DisplayName("публичный список не считает назначения")
        void publicListSkipsAssignmentCounts() {
            when(planRepository.findAll(Sort.by("code"))).thenReturn(List.of(
                    plan(PRO_ID, "pro", "Pro", false)));
            when(limitRepository.findAllByPlanIdIn(any())).thenReturn(List.of(
                    windowLimit(PRO_ID, UsageWindowKind.FIVE_HOURS, "250"),
                    windowLimit(PRO_ID, UsageWindowKind.WEEK, "5000")));

            List<PlanView> views = service.listWithoutAssignments();

            assertEquals(1, views.size());
            assertEquals(0L, views.get(0).assignments());
            verify(userPlanRepository, never()).countByPlanIdIn(any());
            verify(userPlanRepository, never()).countByPlanId(any());
        }

        @Test
        @DisplayName("пустой список планов не ходит в лимиты и назначения")
        void emptyListSkipsLimitAndCountQueries() {
            when(planRepository.findAll(Sort.by("code"))).thenReturn(List.of());

            assertTrue(service.list().isEmpty());
            assertTrue(service.listWithoutAssignments().isEmpty());
            verifyNoInteractions(limitRepository, userPlanRepository);
        }

        private static PlanAssignmentCountProjection count(UUID planId, long total) {
            PlanAssignmentCountProjection projection = org.mockito.Mockito.mock(PlanAssignmentCountProjection.class);
            when(projection.getPlanId()).thenReturn(planId);
            when(projection.getPlanCount()).thenReturn(total);
            return projection;
        }
    }

    @Nested
    @DisplayName("Выбор плана пользователя")
    class Selection {

        @Test
        @DisplayName("явное назначение побеждает free")
        void assignmentWinsOverFree() {
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(
                    UserUsagePlan.builder().userId(USER_ID).planId(PRO_ID).build()));
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(limitRepository.findAllByPlanId(PRO_ID)).thenReturn(List.of(
                    windowLimit(PRO_ID, UsageWindowKind.FIVE_HOURS, "250"),
                    windowLimit(PRO_ID, UsageWindowKind.WEEK, "5000"),
                    cap(PRO_ID, UsageWindowKind.WEEK, "1500", UsageResource.TOOL, null, null, null)));

            PlanDefinition definition = service.definition(USER_ID);

            assertTrue(definition.assigned());
            assertEquals("pro", definition.plan().getCode());
            assertEquals(limits("250", "5000"), definition.limits());
            assertEquals(1, definition.caps().size());
            verify(planRepository, never()).findByCode(any());
        }

        @Test
        @DisplayName("истёкший срок план не действует — пользователь на free")
        void expiredAssignmentFallsBackToFree() {
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(UserUsagePlan.builder()
                    .userId(USER_ID).planId(PRO_ID).assignedAt(NOW.minusDays(31))
                    .expiresAt(NOW).source(PlanSource.GIFT).build()));
            when(planRepository.findByCode("free"))
                    .thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));
            when(limitRepository.findAllByPlanId(FREE_ID)).thenReturn(List.of(
                    windowLimit(FREE_ID, UsageWindowKind.FIVE_HOURS, "5"),
                    windowLimit(FREE_ID, UsageWindowKind.WEEK, "100")));

            PlanDefinition definition = service.definition(USER_ID);

            assertFalse(definition.assigned());
            assertEquals("free", definition.plan().getCode());
        }

        @Test
        @DisplayName("срок в будущем — назначение действует")
        void futureExpiryIsActive() {
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.of(UserUsagePlan.builder()
                    .userId(USER_ID).planId(PRO_ID).assignedAt(NOW.minusDays(1))
                    .expiresAt(NOW.plusNanos(1)).source(PlanSource.GIFT).build()));
            when(planRepository.findById(PRO_ID))
                    .thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(limitRepository.findAllByPlanId(PRO_ID)).thenReturn(List.of(
                    windowLimit(PRO_ID, UsageWindowKind.FIVE_HOURS, "250"),
                    windowLimit(PRO_ID, UsageWindowKind.WEEK, "5000")));

            PlanDefinition definition = service.definition(USER_ID);

            assertTrue(definition.assigned());
            assertEquals("pro", definition.plan().getCode());
        }

        @Test
        @DisplayName("без строки назначения — free, assigned == false")
        void noAssignmentMeansFree() {
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());
            when(planRepository.findByCode("free")).thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));
            when(limitRepository.findAllByPlanId(FREE_ID)).thenReturn(List.of(
                    windowLimit(FREE_ID, UsageWindowKind.FIVE_HOURS, "5"),
                    windowLimit(FREE_ID, UsageWindowKind.WEEK, "100")));

            PlanDefinition definition = service.definition(USER_ID);

            assertFalse(definition.assigned());
            assertEquals("free", definition.plan().getCode());
            assertEquals(limits("5", "100"), definition.limits());
            assertTrue(definition.caps().isEmpty());
        }

        @Test
        @DisplayName("free отсутствует — IllegalStateException, а не безлимит")
        void missingFreeFails() {
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());
            when(planRepository.findByCode("free")).thenReturn(Optional.empty());

            assertThrows(IllegalStateException.class, () -> service.definition(USER_ID));
        }

        @Test
        @DisplayName("у плана не хватает общего лимита окна — IllegalStateException")
        void missingWindowLimitFails() {
            when(userPlanRepository.findByUserId(USER_ID)).thenReturn(Optional.empty());
            when(planRepository.findByCode("free")).thenReturn(Optional.of(plan(FREE_ID, "free", "Free", true)));
            when(limitRepository.findAllByPlanId(FREE_ID)).thenReturn(List.of(
                    windowLimit(FREE_ID, UsageWindowKind.FIVE_HOURS, "5")));

            assertThrows(IllegalStateException.class, () -> service.definition(USER_ID));
        }
    }

    @Nested
    @DisplayName("Просмотр плана")
    class View {

        @Test
        @DisplayName("возвращает оба лимита, потолки и число назначений")
        void returnsLimitsAndAssignments() {
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.of(plan(PRO_ID, "pro", "Pro", false)));
            when(limitRepository.findAllByPlanId(PRO_ID)).thenReturn(List.of(
                    windowLimit(PRO_ID, UsageWindowKind.FIVE_HOURS, "5"),
                    windowLimit(PRO_ID, UsageWindowKind.WEEK, "100"),
                    cap(PRO_ID, UsageWindowKind.WEEK, "40", UsageResource.TOOL, null,
                            "web", "web_search")));
            when(userPlanRepository.countByPlanId(PRO_ID)).thenReturn(3L);

            PlanView view = service.view(PRO_ID);

            assertEquals("pro", view.plan().getCode());
            assertEquals(limits("5", "100"), view.limits());
            assertEquals(1, view.caps().size());
            assertEquals(3L, view.assignments());
        }

        @Test
        @DisplayName("неизвестный план — 404")
        void missingPlanFails() {
            when(planRepository.findById(PRO_ID)).thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class, () -> service.view(PRO_ID));
            verifyNoInteractions(limitRepository, userPlanRepository);
        }
    }

    @Nested
    @DisplayName("Системный план")
    class SystemPlan {

        @Test
        @DisplayName("freePlan() возвращает строку, найденную по коду")
        void freePlanReturnsRow() {
            UsagePlan free = plan(FREE_ID, "free", "Free", true);
            when(planRepository.findByCode("free")).thenReturn(Optional.of(free));

            assertSame(free, service.freePlan());
        }

        @Test
        @DisplayName("free отсутствует — IllegalStateException")
        void missingFreeFails() {
            when(planRepository.findByCode("free")).thenReturn(Optional.empty());

            IllegalStateException error = assertThrows(IllegalStateException.class,
                    service::freePlan);

            assertEquals("The free plan is missing", error.getMessage());
        }
    }
}
