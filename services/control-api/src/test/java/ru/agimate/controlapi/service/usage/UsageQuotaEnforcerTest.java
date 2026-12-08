package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.usage.UsageTotalsService.UsageSum;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageQuotaEnforcer: квота кошелька провайдера по балансовой сумме окна")
class UsageQuotaEnforcerTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_ID = UUID.randomUUID();

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);
    private static final LocalDateTime FIVE_RESET = NOW.plusHours(2);
    private static final LocalDateTime WEEK_RESET = NOW.plusDays(3);
    private static final String FIVE_RESET_TEXT = "Обновится в 14:00 UTC.";
    private static final String WEEK_RESET_TEXT = "Обновится 11 декабря, 12:00 UTC.";

    @Mock
    private UsageQuotaService usageQuotaService;
    @Mock
    private UsageTotalsService totalsService;
    @Mock
    private UsageWindowService windowService;

    private UsageQuotaEnforcer enforcer;

    @BeforeEach
    void setUp() {
        enforcer = new UsageQuotaEnforcer(usageQuotaService, totalsService, windowService,
                Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    private static UsageQuota quota(UsageWindowKind window, long limit) {
        return UsageQuota.builder()
                .id(UUID.randomUUID())
                .providerId(PROVIDER_ID)
                .window(window)
                .limitAmount(limit)
                .build();
    }

    /** The refusal reads the reset moment of the window it names. */
    private void givenActiveWindows() {
        when(windowService.states(USER_ID, NOW)).thenReturn(Map.of(
                UsageWindowKind.FIVE_HOURS,
                new WindowState(NOW.minusHours(3), FIVE_RESET, true),
                UsageWindowKind.WEEK,
                new WindowState(NOW.minusDays(4), WEEK_RESET, true)));
    }

    @Nested
    @DisplayName("провайдерский кошелёк")
    class Provider {

        @Test
        @DisplayName("квот нет — ограничений нет, суммы и окна не читаются")
        void noQuotasIsUnlimited() {
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of());

            assertDoesNotThrow(() -> enforcer.check(PROVIDER_ID, USER_ID));
            verifyNoInteractions(totalsService, windowService);
        }

        @Test
        @DisplayName("сравнивает очки, а не токены")
        void pointsMetricReadsPoints() {
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(
                    quota(UsageWindowKind.FIVE_HOURS, 100)));
            when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.FIVE_HOURS))
                    .thenReturn(new UsageSum(new BigDecimal("50"), 1_000_000, 0));

            assertDoesNotThrow(() -> enforcer.check(PROVIDER_ID, USER_ID));
            verifyNoInteractions(windowService);
        }

        @Test
        @DisplayName("под лимитом проходит, предел — это включительно: used >= limit")
        void limitIsInclusive() {
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(
                    quota(UsageWindowKind.WEEK, 10)));
            when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.WEEK))
                    .thenReturn(new UsageSum(new BigDecimal("9.999999"), 0, 0));

            assertDoesNotThrow(() -> enforcer.check(PROVIDER_ID, USER_ID));
        }

        @Test
        @DisplayName("очки на пределе → отказ называет момент сброса окна")
        void pointsLimitExceeded() {
            givenActiveWindows();
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(
                    quota(UsageWindowKind.FIVE_HOURS, 100)));
            when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.FIVE_HOURS))
                    .thenReturn(new UsageSum(new BigDecimal("100"), 0, 0));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.check(PROVIDER_ID, USER_ID));

            assertTrue(e.getMessage().contains("Пятичасовой"), e.getMessage());
            assertTrue(e.getMessage().contains("на провайдера"), e.getMessage());
            assertTrue(e.getMessage().endsWith(FIVE_RESET_TEXT), e.getMessage());
        }

        @Test
        @DisplayName("окно истекло между чтениями — квота пропускается, а не отказывает")
        void inactiveWindowAtRefusalIsSkipped() {
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(
                    quota(UsageWindowKind.FIVE_HOURS, 100),
                    quota(UsageWindowKind.WEEK, 10)));
            when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.FIVE_HOURS))
                    .thenReturn(new UsageSum(new BigDecimal("100"), 0, 0));
            when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.WEEK))
                    .thenReturn(new UsageSum(new BigDecimal("10"), 0, 0));
            when(windowService.states(USER_ID, NOW)).thenReturn(Map.of(
                    UsageWindowKind.FIVE_HOURS, new WindowState(null, null, false),
                    UsageWindowKind.WEEK, new WindowState(NOW.minusDays(4), WEEK_RESET, true)));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.check(PROVIDER_ID, USER_ID));

            assertEquals(UsageWindowKind.WEEK, e.getWindow(),
                    "истёкшая пятичасовая квота пропущена, отказ — по недельной");
            assertTrue(e.getMessage().endsWith(WEEK_RESET_TEXT), e.getMessage());
        }

        @Test
        @DisplayName("отказ называет окно плана и его момент сброса")
        void refusalCarriesTheWindow() {
            givenActiveWindows();
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(
                    quota(UsageWindowKind.WEEK, 10)));
            when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.WEEK))
                    .thenReturn(new UsageSum(new BigDecimal("10"), 0, 0));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.check(PROVIDER_ID, USER_ID));

            assertEquals(UsageWindowKind.WEEK, e.getWindow());
            assertTrue(e.getMessage().contains("Недельный"), e.getMessage());
            assertTrue(e.getMessage().endsWith(WEEK_RESET_TEXT), e.getMessage());
        }
    }

    @Test
    @DisplayName("отказ называет окно и цель")
    void messageNamesTheQuota() {
        givenActiveWindows();
        when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(
                quota(UsageWindowKind.WEEK, 10)));
        when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.WEEK))
                .thenReturn(new UsageSum(new BigDecimal("10"), 0, 0));

        QuotaExceededException e = assertThrows(QuotaExceededException.class,
                () -> enforcer.check(PROVIDER_ID, USER_ID));

        assertTrue(e.getMessage().contains("Недельный"), e.getMessage());
        assertTrue(e.getMessage().contains("трат"), e.getMessage());
        verify(totalsService).totals(PROVIDER_ID, USER_ID, UsageWindowKind.WEEK);
    }
}
