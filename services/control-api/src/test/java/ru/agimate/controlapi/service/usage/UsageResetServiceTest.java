package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.controlapi.database.entities.UsageReset;
import ru.agimate.controlapi.database.enums.ResetReason;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageResetRepository;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.PlanUsage;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.WindowSum;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanDefinition;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageResetService: продажа сброса и выдача поддержкой")
class UsageResetServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 10, 0);
    private static final LocalDateTime RESETS_AT = NOW.plusHours(3);
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final PlanLimits LIMITS = new PlanLimits(new BigDecimal("250"),
            new BigDecimal("5000"));

    @Mock
    private UsageResetRepository resetRepository;
    @Mock
    private UsageWindowService windowService;
    @Mock
    private PlanTotalsService totalsService;
    @Mock
    private UsagePlanService planService;

    private UsageResetService service;

    @BeforeEach
    void setUp() {
        service = new UsageResetService(resetRepository, windowService, totalsService, planService,
                Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    private static PlanDefinition definition() {
        return new PlanDefinition(null, false, LIMITS, List.of());
    }

    private static PlanUsage totals(String fiveHours, String week) {
        return new PlanUsage(Map.of(), Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowSum(new BigDecimal(fiveHours), 1),
                UsageWindowKind.WEEK, new WindowSum(new BigDecimal(week), 1)), List.of());
    }

    private static Map<UsageWindowKind, WindowState> runningFiveHours() {
        return Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowState(NOW.minusHours(2), RESETS_AT, true),
                UsageWindowKind.WEEK, new WindowState(NOW.minusDays(2), NOW.plusDays(5), true));
    }

    private static UsageReset recorded(UUID userId) {
        return UsageReset.builder().userId(userId).window(UsageWindowKind.FIVE_HOURS)
                .reason(ResetReason.PURCHASE).externalRef("pay-1").build();
    }

    @Nested
    @DisplayName("покупка сброса")
    class Purchase {

        @Test
        @DisplayName("повтор по external_ref не сдвигает окно второй раз")
        void retryDoesNotShiftWindow() {
            when(resetRepository.insert(eq(USER_ID), eq(UsageWindowKind.FIVE_HOURS),
                    eq(ResetReason.PURCHASE), eq("pay-1"), any(), eq(NOW))).thenReturn(0);
            when(resetRepository.findByExternalRef("pay-1")).thenReturn(Optional.of(recorded(USER_ID)));
            when(windowService.states(USER_ID, NOW)).thenReturn(runningFiveHours());

            UsageResetService.PurchaseResult result = service.purchase(USER_ID, "pay-1");

            assertFalse(result.applied());
            assertEquals(RESETS_AT, result.resetsAt());
            verify(windowService, never()).reset(any(), any(), any());
            verifyNoInteractions(totalsService, planService);
        }

        @Test
        @DisplayName("external_ref другого пользователя — 409, окно не трогается")
        void foreignExternalRefIsConflict() {
            when(resetRepository.insert(eq(USER_ID), eq(UsageWindowKind.FIVE_HOURS),
                    eq(ResetReason.PURCHASE), eq("pay-1"), any(), eq(NOW))).thenReturn(0);
            when(resetRepository.findByExternalRef("pay-1"))
                    .thenReturn(Optional.of(recorded(UUID.randomUUID())));

            assertThrows(ConflictStatusException.class, () -> service.purchase(USER_ID, "pay-1"));
            verify(windowService, never()).reset(any(), any(), any());
            verifyNoInteractions(totalsService, planService);
        }

        @Test
        @DisplayName("покупка без внешней ссылки — 400")
        void blankExternalRefIsRejected() {
            assertThrows(BadRequestStatusException.class, () -> service.purchase(USER_ID, " "));
            verifyNoInteractions(resetRepository, windowService, totalsService, planService);
        }

        @Test
        @DisplayName("покупка при неисчерпанном пятичасовом окне — 409")
        void notExhaustedIsConflict() {
            when(resetRepository.insert(eq(USER_ID), eq(UsageWindowKind.FIVE_HOURS),
                    eq(ResetReason.PURCHASE), any(), any(), eq(NOW))).thenReturn(1);
            when(planService.definition(USER_ID)).thenReturn(definition());
            when(totalsService.totals(USER_ID)).thenReturn(totals("249", "1000"));

            assertThrows(ConflictStatusException.class, () -> service.purchase(USER_ID, "pay-1"));
            verify(windowService, never()).reset(any(), any(), any());
        }

        @Test
        @DisplayName("покупка при исчерпанной неделе — 409")
        void exhaustedWeekIsConflict() {
            when(resetRepository.insert(eq(USER_ID), eq(UsageWindowKind.FIVE_HOURS),
                    eq(ResetReason.PURCHASE), any(), any(), eq(NOW))).thenReturn(1);
            when(planService.definition(USER_ID)).thenReturn(definition());
            when(totalsService.totals(USER_ID)).thenReturn(totals("250", "5000"));

            assertThrows(ConflictStatusException.class, () -> service.purchase(USER_ID, "pay-1"));
            verify(windowService, never()).reset(any(), any(), any());
        }

        @Test
        @DisplayName("исчерпанное 5ч и свободная неделя сбрасывают пятичасовое окно")
        void exhaustedFiveHoursWithFreeWeekResets() {
            when(resetRepository.insert(eq(USER_ID), eq(UsageWindowKind.FIVE_HOURS),
                    eq(ResetReason.PURCHASE), eq("pay-1"), any(), eq(NOW))).thenReturn(1);
            when(planService.definition(USER_ID)).thenReturn(definition());
            when(totalsService.totals(USER_ID)).thenReturn(totals("250", "4999"));
            when(windowService.reset(USER_ID, UsageWindowKind.FIVE_HOURS, NOW)).thenReturn(true);

            UsageResetService.PurchaseResult result = service.purchase(USER_ID, "pay-1");

            assertTrue(result.applied());
            assertEquals(NOW.plusHours(5), result.resetsAt());
            verify(windowService).reset(USER_ID, UsageWindowKind.FIVE_HOURS, NOW);
        }
    }

    @Nested
    @DisplayName("выдача сброса поддержкой")
    class Grant {

        @Test
        @DisplayName("пишет журнал и принудительно сбрасывает окно")
        void writesJournalAndResets() {
            when(windowService.reset(USER_ID, UsageWindowKind.WEEK, NOW)).thenReturn(true);

            boolean applied = service.grant(USER_ID, UsageWindowKind.WEEK, ResetReason.SUPPORT,
                    ACTOR_ID);

            assertTrue(applied);
            verify(resetRepository).insert(eq(USER_ID), eq(UsageWindowKind.WEEK),
                    eq(ResetReason.SUPPORT), eq(null), eq(ACTOR_ID), eq(NOW));
            verify(windowService).reset(USER_ID, UsageWindowKind.WEEK, NOW);
            verifyNoInteractions(totalsService, planService);
        }

        @Test
        @DisplayName("пользователю без якоря окно не сдвигается — applied=false")
        void grantWithoutAnchorReportsFalse() {
            when(windowService.reset(USER_ID, UsageWindowKind.WEEK, NOW)).thenReturn(false);

            boolean applied = service.grant(USER_ID, UsageWindowKind.WEEK, ResetReason.SUPPORT,
                    ACTOR_ID);

            assertFalse(applied);
            verify(resetRepository, never()).insert(any(UUID.class), any(UsageWindowKind.class),
                    any(ResetReason.class), any(), any(), any());
        }

        @Test
        @DisplayName("покупка через grant не выдаётся — 400")
        void purchaseIsRejected() {
            assertThrows(BadRequestStatusException.class, () -> service.grant(USER_ID,
                    UsageWindowKind.FIVE_HOURS, ResetReason.PURCHASE, ACTOR_ID));
            verifyNoInteractions(resetRepository, windowService);
        }

        @Test
        @DisplayName("повышение плана приходит через grant с причиной UPGRADE")
        void upgradeIsGranted() {
            when(windowService.reset(USER_ID, UsageWindowKind.WEEK, NOW)).thenReturn(true);

            boolean applied = service.grant(USER_ID, UsageWindowKind.WEEK, ResetReason.UPGRADE,
                    ACTOR_ID);

            assertTrue(applied);
            verify(resetRepository).insert(eq(USER_ID), eq(UsageWindowKind.WEEK),
                    eq(ResetReason.UPGRADE), eq(null), eq(ACTOR_ID), eq(NOW));
            verify(windowService).reset(USER_ID, UsageWindowKind.WEEK, NOW);
        }
    }
}
