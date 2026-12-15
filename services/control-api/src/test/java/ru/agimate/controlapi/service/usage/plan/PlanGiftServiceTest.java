package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.enums.PlanChangeCause;
import ru.agimate.controlapi.database.repositories.UserPlanChangeRepository;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanDefinition;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PlanGiftService: выдача подарка на 30 дней")
class PlanGiftServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 15, 10, 0);
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final UUID FREE_ID = UUID.randomUUID();

    @Mock
    private UsagePlanService usagePlanService;
    @Mock
    private UsagePlanAssignmentService assignmentService;
    @Mock
    private UserPlanChangeRepository changeRepository;

    private PlanGiftService service;

    @BeforeEach
    void setUp() {
        service = new PlanGiftService(usagePlanService, assignmentService, changeRepository,
                Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    private static UsagePlan plan(UUID id, String code, boolean system) {
        return UsagePlan.builder().id(id).code(code).name(code).isSystem(system).build();
    }

    @Test
    @DisplayName("подарок несуществующего плана — 404")
    void missingPlanIsNotFound() {
        when(usagePlanService.plan(PLAN_ID)).thenThrow(new NotFoundStatusException("Plan not found"));

        assertThrows(NotFoundStatusException.class, () -> service.grant(USER_ID, PLAN_ID));
        verifyNoInteractions(assignmentService, changeRepository);
    }

    @Test
    @DisplayName("системный план подарить нельзя — 400")
    void systemPlanIsRejected() {
        when(usagePlanService.plan(FREE_ID)).thenReturn(plan(FREE_ID, "free", true));

        BadRequestStatusException error = assertThrows(BadRequestStatusException.class,
                () -> service.grant(USER_ID, FREE_ID));

        assertEquals("A system plan cannot be gifted", error.getMessage());
        verifyNoInteractions(assignmentService);
    }

    @Test
    @DisplayName("отключённый план подарить нельзя — 409")
    void disabledPlanIsRejected() {
        when(usagePlanService.plan(PLAN_ID)).thenReturn(UsagePlan.builder()
                .id(PLAN_ID).code("pro").isSystem(false).enabled(false).build());

        ConflictStatusException error = assertThrows(ConflictStatusException.class,
                () -> service.grant(USER_ID, PLAN_ID));

        assertEquals("The plan is disabled", error.getMessage());
        verifyNoInteractions(assignmentService, changeRepository);
    }

    @Test
    @DisplayName("повторный подарок — 409, даже после истечения срока")
    void secondGiftIsRejected() {
        when(usagePlanService.plan(PLAN_ID)).thenReturn(plan(PLAN_ID, "pro", false));
        when(changeRepository.existsByUserIdAndCause(USER_ID, PlanChangeCause.GIFT_GRANT))
                .thenReturn(true);

        ConflictStatusException error = assertThrows(ConflictStatusException.class,
                () -> service.grant(USER_ID, PLAN_ID));

        assertEquals("The gift was already granted", error.getMessage());
        verifyNoInteractions(assignmentService);
    }

    @Test
    @DisplayName("активный план уже есть — 409")
    void activePlanIsRejected() {
        when(usagePlanService.plan(PLAN_ID)).thenReturn(plan(PLAN_ID, "pro", false));
        when(changeRepository.existsByUserIdAndCause(USER_ID, PlanChangeCause.GIFT_GRANT))
                .thenReturn(false);
        when(usagePlanService.definition(USER_ID)).thenReturn(new PlanDefinition(
                plan(UUID.randomUUID(), "start", false), true,
                new PlanLimits(new BigDecimal("250"), new BigDecimal("5000")), List.of()));

        ConflictStatusException error = assertThrows(ConflictStatusException.class,
                () -> service.grant(USER_ID, PLAN_ID));

        assertEquals("A plan is already assigned", error.getMessage());
        verifyNoInteractions(assignmentService);
    }

    @Test
    @DisplayName("успешный подарок назначает план ровно на 30 дней")
    void grantsPlanForThirtyDays() {
        when(usagePlanService.plan(PLAN_ID)).thenReturn(plan(PLAN_ID, "pro", false));
        when(changeRepository.existsByUserIdAndCause(USER_ID, PlanChangeCause.GIFT_GRANT))
                .thenReturn(false);
        when(usagePlanService.definition(USER_ID)).thenReturn(new PlanDefinition(
                plan(FREE_ID, "free", true), false,
                new PlanLimits(new BigDecimal("5"), new BigDecimal("100")), List.of()));

        service.grant(USER_ID, PLAN_ID);

        verify(assignmentService).assignGift(USER_ID, PLAN_ID, NOW, NOW.plusDays(30));
    }

    @Test
    @DisplayName("явное назначение системного free подарку не мешает")
    void explicitFreeAssignmentAllowsGift() {
        when(usagePlanService.plan(PLAN_ID)).thenReturn(plan(PLAN_ID, "pro", false));
        when(changeRepository.existsByUserIdAndCause(USER_ID, PlanChangeCause.GIFT_GRANT))
                .thenReturn(false);
        when(usagePlanService.definition(USER_ID)).thenReturn(new PlanDefinition(
                plan(FREE_ID, "free", true), true,
                new PlanLimits(new BigDecimal("5"), new BigDecimal("100")), List.of()));

        service.grant(USER_ID, PLAN_ID);

        verify(assignmentService).assignGift(USER_ID, PLAN_ID, NOW, NOW.plusDays(30));
    }

    @Test
    @DisplayName("гонка двух подарков превращает нарушение уникальности в 409")
    void concurrentGiftBecomesConflict() {
        when(usagePlanService.plan(PLAN_ID)).thenReturn(plan(PLAN_ID, "pro", false));
        when(changeRepository.existsByUserIdAndCause(USER_ID, PlanChangeCause.GIFT_GRANT))
                .thenReturn(false);
        when(usagePlanService.definition(USER_ID)).thenReturn(new PlanDefinition(
                plan(FREE_ID, "free", true), false,
                new PlanLimits(new BigDecimal("5"), new BigDecimal("100")), List.of()));
        doThrow(new DataIntegrityViolationException("duplicate"))
                .when(assignmentService).assignGift(USER_ID, PLAN_ID, NOW, NOW.plusDays(30));

        ConflictStatusException error = assertThrows(ConflictStatusException.class,
                () -> service.grant(USER_ID, PLAN_ID));

        assertEquals("The gift was already granted", error.getMessage());
        verify(assignmentService).assignGift(USER_ID, PLAN_ID, NOW, NOW.plusDays(30));
    }
}
