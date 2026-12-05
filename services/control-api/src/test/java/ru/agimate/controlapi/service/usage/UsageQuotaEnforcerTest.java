package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.repositories.UsageQuotaRepository;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.usage.QuotaScope.LlmScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ProviderScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ToolScope;
import ru.agimate.controlapi.service.usage.UsageTotalsService.UsageSum;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageQuotaEnforcer: квота проверяется по точной сумме окна")
class UsageQuotaEnforcerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_ID = UUID.randomUUID();

    @Mock
    private UsageQuotaRepository quotaRepository;
    @Mock
    private UsageTotalsService totalsService;

    @InjectMocks
    private UsageQuotaEnforcer enforcer;

    private static UsageQuota providerQuota(SlidingWindow window, QuotaMetric metric, long limit) {
        return UsageQuota.builder()
                .id(UUID.randomUUID())
                .providerId(PROVIDER_ID)
                .window(window)
                .limitAmount(limit)
                .metric(metric)
                .build();
    }

    private static UsageQuota resourceQuota(UsageResource resource, String purpose,
                                            String connectorCode, String toolName,
                                            SlidingWindow window, QuotaMetric metric, long limit) {
        return UsageQuota.builder()
                .id(UUID.randomUUID())
                .resource(resource)
                .modelPurpose(purpose)
                .connectorCode(connectorCode)
                .toolName(toolName)
                .window(window)
                .limitAmount(limit)
                .metric(metric)
                .build();
    }

    @Nested
    @DisplayName("провайдерская область")
    class Provider {

        @Test
        @DisplayName("квот нет — ограничений нет, суммы не читаются")
        void noQuotasIsUnlimited() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of());

            assertDoesNotThrow(() -> enforcer.check(new ProviderScope(PROVIDER_ID), USER_ID));
            verifyNoInteractions(totalsService);
        }

        @Test
        @DisplayName("POINTS сравнивает очки, а не токены")
        void pointsMetricReadsPoints() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(
                    providerQuota(SlidingWindow.DAY, QuotaMetric.POINTS, 100)));
            when(totalsService.totals(new ProviderScope(PROVIDER_ID), USER_ID, SlidingWindow.DAY))
                    .thenReturn(new UsageSum(new BigDecimal("50"), 1_000_000, 0));

            assertDoesNotThrow(() -> enforcer.check(new ProviderScope(PROVIDER_ID), USER_ID));
        }

        @Test
        @DisplayName("POINTS на пределе → отказ с русским текстом про старение трат")
        void pointsLimitExceeded() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(
                    providerQuota(SlidingWindow.DAY, QuotaMetric.POINTS, 100)));
            when(totalsService.totals(new ProviderScope(PROVIDER_ID), USER_ID, SlidingWindow.DAY))
                    .thenReturn(new UsageSum(new BigDecimal("100"), 0, 0));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.check(new ProviderScope(PROVIDER_ID), USER_ID));

            assertTrue(e.getMessage().contains("Дневной"), e.getMessage());
            assertTrue(e.getMessage().contains("освобождается по мере старения трат"), e.getMessage());
        }

        @Test
        @DisplayName("TOKENS сравнивает токены, а не очки")
        void tokensMetricReadsTokens() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(
                    providerQuota(SlidingWindow.MONTH, QuotaMetric.TOKENS, 500)));
            when(totalsService.totals(new ProviderScope(PROVIDER_ID), USER_ID, SlidingWindow.MONTH))
                    .thenReturn(new UsageSum(new BigDecimal("1000000"), 100, 0));

            assertDoesNotThrow(() -> enforcer.check(new ProviderScope(PROVIDER_ID), USER_ID));
        }

        @Test
        @DisplayName("TOKENS на пределе → отказ")
        void tokensLimitExceeded() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(
                    providerQuota(SlidingWindow.MONTH, QuotaMetric.TOKENS, 500)));
            when(totalsService.totals(new ProviderScope(PROVIDER_ID), USER_ID, SlidingWindow.MONTH))
                    .thenReturn(new UsageSum(BigDecimal.ZERO, 500, 0));

            assertThrows(QuotaExceededException.class,
                    () -> enforcer.check(new ProviderScope(PROVIDER_ID), USER_ID));
        }
    }

    @Nested
    @DisplayName("ресурсные области")
    class Resource {

        @Test
        @DisplayName("LLM-квота назначения читается по ресурсу и назначению")
        void llmPurposeQuota() {
            when(quotaRepository.findAllByResourceAndModelPurpose(UsageResource.LLM, LlmPurpose.CHAT.name()))
                    .thenReturn(List.of(resourceQuota(UsageResource.LLM, LlmPurpose.CHAT.name(),
                            null, null, SlidingWindow.THREE_HOURS, QuotaMetric.POINTS, 10)));
            when(totalsService.totals(new LlmScope(LlmPurpose.CHAT), USER_ID, SlidingWindow.THREE_HOURS))
                    .thenReturn(new UsageSum(new BigDecimal("10"), 0, 0));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.check(new LlmScope(LlmPurpose.CHAT), USER_ID));

            assertTrue(e.getMessage().contains("чат"), e.getMessage());
        }

        @Test
        @DisplayName("TOOL-квота читается по ресурсу, коннектору и имени инструмента")
        void toolQuota() {
            when(quotaRepository.findAllByResourceAndConnectorCodeAndToolName(
                    UsageResource.TOOL, "web", "web_search"))
                    .thenReturn(List.of(resourceQuota(UsageResource.TOOL, null, "web", "web_search",
                            SlidingWindow.DAY, QuotaMetric.POINTS, 10)));
            when(totalsService.totals(new ToolScope("web", "web_search"), USER_ID, SlidingWindow.DAY))
                    .thenReturn(new UsageSum(new BigDecimal("9"), 0, 0));

            assertDoesNotThrow(() -> enforcer.check(new ToolScope("web", "web_search"), USER_ID));
            verify(totalsService).totals(new ToolScope("web", "web_search"), USER_ID, SlidingWindow.DAY);
        }

        @Test
        @DisplayName("ресурсная квота без строк — без ограничений")
        void noResourceQuotas() {
            when(quotaRepository.findAllByResourceAndModelPurpose(UsageResource.LLM, LlmPurpose.IMAGE.name()))
                    .thenReturn(List.of());

            assertDoesNotThrow(() -> enforcer.check(new LlmScope(LlmPurpose.IMAGE), USER_ID));
            verifyNoInteractions(totalsService);
        }

        @Test
        @DisplayName("под лимитом проходит, предел — это включительно: used >= limit")
        void limitIsInclusive() {
            when(quotaRepository.findAllByResourceAndModelPurpose(UsageResource.LLM, LlmPurpose.CHAT.name()))
                    .thenReturn(List.of(resourceQuota(UsageResource.LLM, LlmPurpose.CHAT.name(),
                            null, null, SlidingWindow.WEEK, QuotaMetric.POINTS, 10)));
            when(totalsService.totals(new LlmScope(LlmPurpose.CHAT), USER_ID, SlidingWindow.WEEK))
                    .thenReturn(new UsageSum(new BigDecimal("9.999999"), 0, 0));

            assertDoesNotThrow(() -> enforcer.check(new LlmScope(LlmPurpose.CHAT), USER_ID));
        }

        @Test
        @DisplayName("неизвестное сохранённое назначение выводится как есть, а не роняет проверку")
        void unknownStoredPurposeIsDisplayedAsIs() {
            when(quotaRepository.findAllByResourceAndModelPurpose(UsageResource.LLM, LlmPurpose.CHAT.name()))
                    .thenReturn(List.of(resourceQuota(UsageResource.LLM, "LEGACY_CHAT",
                            null, null, SlidingWindow.DAY, QuotaMetric.POINTS, 10)));
            when(totalsService.totals(new LlmScope(LlmPurpose.CHAT), USER_ID, SlidingWindow.DAY))
                    .thenReturn(new UsageSum(new BigDecimal("10"), 0, 0));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.check(new LlmScope(LlmPurpose.CHAT), USER_ID));

            assertTrue(e.getMessage().contains("LEGACY_CHAT"), e.getMessage());
        }
    }

    @Test
    @DisplayName("отказ называет и окно, и метрику")
    void messageNamesTheQuota() {
        when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(
                providerQuota(SlidingWindow.WEEK, QuotaMetric.TOKENS, 10)));
        when(totalsService.totals(new ProviderScope(PROVIDER_ID), USER_ID, SlidingWindow.WEEK))
                .thenReturn(new UsageSum(BigDecimal.ZERO, 10, 0));

        QuotaExceededException e = assertThrows(QuotaExceededException.class,
                () -> enforcer.check(new ProviderScope(PROVIDER_ID), USER_ID));

        assertTrue(e.getMessage().contains("Недельный"), e.getMessage());
        assertTrue(e.getMessage().contains("токенов"), e.getMessage());
    }
}
