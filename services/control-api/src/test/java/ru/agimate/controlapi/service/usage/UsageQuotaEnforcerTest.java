package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.usage.UsageTotalsService.UsageSum;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageQuotaEnforcer: квота кошелька провайдера по точной сумме окна")
class UsageQuotaEnforcerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_ID = UUID.randomUUID();

    @Mock
    private UsageQuotaService usageQuotaService;
    @Mock
    private UsageTotalsService totalsService;

    @InjectMocks
    private UsageQuotaEnforcer enforcer;

    private static UsageQuota quota(UsageWindowKind window, long limit) {
        return UsageQuota.builder()
                .id(UUID.randomUUID())
                .providerId(PROVIDER_ID)
                .window(window)
                .limitAmount(limit)
                .build();
    }

    @Nested
    @DisplayName("провайдерский кошелёк")
    class Provider {

        @Test
        @DisplayName("квот нет — ограничений нет, суммы не читаются")
        void noQuotasIsUnlimited() {
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of());

            assertDoesNotThrow(() -> enforcer.check(PROVIDER_ID, USER_ID));
            verifyNoInteractions(totalsService);
        }

        @Test
        @DisplayName("сравнивает очки, а не токены")
        void pointsMetricReadsPoints() {
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(
                    quota(UsageWindowKind.FIVE_HOURS, 100)));
            when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.FIVE_HOURS))
                    .thenReturn(new UsageSum(new BigDecimal("50"), 1_000_000, 0));

            assertDoesNotThrow(() -> enforcer.check(PROVIDER_ID, USER_ID));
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
        @DisplayName("очки на пределе → отказ с русским текстом про старение трат")
        void pointsLimitExceeded() {
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(
                    quota(UsageWindowKind.FIVE_HOURS, 100)));
            when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.FIVE_HOURS))
                    .thenReturn(new UsageSum(new BigDecimal("100"), 0, 0));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.check(PROVIDER_ID, USER_ID));

            assertTrue(e.getMessage().contains("Пятичасовой"), e.getMessage());
            assertTrue(e.getMessage().contains("на провайдера"), e.getMessage());
            assertTrue(e.getMessage().contains("освобождается по мере старения трат"), e.getMessage());
        }

        @Test
        @DisplayName("отказ называет окно плана так, чтобы агент мог его выждать")
        void refusalCarriesTheWindow() {
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(
                    quota(UsageWindowKind.WEEK, 10)));
            when(totalsService.totals(PROVIDER_ID, USER_ID, UsageWindowKind.WEEK))
                    .thenReturn(new UsageSum(new BigDecimal("10"), 0, 0));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.check(PROVIDER_ID, USER_ID));

            assertEquals(UsageWindowKind.WEEK, e.getWindow());
            assertTrue(e.getMessage().contains("Недельный"), e.getMessage());
        }
    }

    @Test
    @DisplayName("отказ называет окно и цель")
    void messageNamesTheQuota() {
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
