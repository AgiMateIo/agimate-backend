package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.enums.ResetReason;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.usage.UsageResetService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanDefinition;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsagePlanAssignmentService: сброс окон при повышении плана")
class UsagePlanAssignmentServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final UUID ACTOR_ID = UUID.randomUUID();

    @Mock
    private UsagePlanService planService;
    @Mock
    private UsageResetService resetService;

    private UsagePlanAssignmentService service;

    @BeforeEach
    void setUp() {
        service = new UsagePlanAssignmentService(planService, resetService);
    }

    private static PlanDefinition definition(String fiveHours, String week) {
        return new PlanDefinition(null, true,
                new PlanLimits(new BigDecimal(fiveHours), new BigDecimal(week)), List.of());
    }

    @Nested
    @DisplayName("повышение")
    class Upgrade {

        @Test
        @DisplayName("более высокий недельный лимит сбрасывает оба окна")
        void higherWeekResetsBothWindows() {
            when(planService.definition(USER_ID)).thenReturn(
                    definition("100", "1000"), definition("100", "2000"));

            service.assign(USER_ID, PLAN_ID, ACTOR_ID);

            verify(planService).assign(USER_ID, PLAN_ID, ACTOR_ID);
            verify(resetService).grant(USER_ID, UsageWindowKind.FIVE_HOURS,
                    ResetReason.UPGRADE, ACTOR_ID);
            verify(resetService).grant(USER_ID, UsageWindowKind.WEEK, ResetReason.UPGRADE,
                    ACTOR_ID);
        }

        @Test
        @DisplayName("при равной неделе более высокий пятичасовой лимит тоже повышение")
        void higherFiveHoursWithSameWeekIsUpgrade() {
            when(planService.definition(USER_ID)).thenReturn(
                    definition("100", "2000"), definition("150", "2000"));

            service.assign(USER_ID, PLAN_ID, ACTOR_ID);

            verify(resetService).grant(USER_ID, UsageWindowKind.FIVE_HOURS,
                    ResetReason.UPGRADE, ACTOR_ID);
            verify(resetService).grant(USER_ID, UsageWindowKind.WEEK, ResetReason.UPGRADE,
                    ACTOR_ID);
        }
    }

    @Test
    @DisplayName("подарок с повышением лимитов сбрасывает оба окна без актора")
    void giftUpgradeResetsBothWindows() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 10, 0);
        LocalDateTime expiresAt = now.plusDays(30);
        when(planService.definition(USER_ID)).thenReturn(
                definition("5", "100"), definition("250", "5000"));

        service.assignGift(USER_ID, PLAN_ID, now, expiresAt);

        verify(planService).assignGift(USER_ID, PLAN_ID, now, expiresAt);
        verify(resetService).grant(USER_ID, UsageWindowKind.FIVE_HOURS,
                ResetReason.UPGRADE, null);
        verify(resetService).grant(USER_ID, UsageWindowKind.WEEK, ResetReason.UPGRADE, null);
    }

    @Test
    @DisplayName("подарок с понижением лимитов окна не сбрасывает")
    void giftDowngradeResetsNothing() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 10, 0);
        LocalDateTime expiresAt = now.plusDays(30);
        when(planService.definition(USER_ID)).thenReturn(
                definition("250", "5000"), definition("5", "100"));

        service.assignGift(USER_ID, PLAN_ID, now, expiresAt);

        verify(planService).assignGift(USER_ID, PLAN_ID, now, expiresAt);
        verifyNoInteractions(resetService);
    }

    @Nested
    @DisplayName("не повышение")
    class NoUpgrade {

        @Test
        @DisplayName("понижение не сбрасывает ничего")
        void downgradeResetsNothing() {
            when(planService.definition(USER_ID)).thenReturn(
                    definition("200", "5000"), definition("100", "3000"));

            service.assign(USER_ID, PLAN_ID, ACTOR_ID);

            verify(planService).assign(USER_ID, PLAN_ID, ACTOR_ID);
            verifyNoInteractions(resetService);
        }

        @Test
        @DisplayName("тот же план не сбрасывает ничего")
        void samePlanResetsNothing() {
            when(planService.definition(USER_ID)).thenReturn(
                    definition("100", "2000"), definition("100", "2000"));

            service.assign(USER_ID, PLAN_ID, ACTOR_ID);

            verify(planService).assign(USER_ID, PLAN_ID, ACTOR_ID);
            verifyNoInteractions(resetService);
        }
    }
}
