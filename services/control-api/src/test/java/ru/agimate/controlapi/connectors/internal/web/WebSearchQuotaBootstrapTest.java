package ru.agimate.controlapi.connectors.internal.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.repositories.UsageQuotaRepository;
import ru.agimate.controlapi.service.usage.Points;
import ru.agimate.controlapi.service.usage.ToolPrice;
import ru.agimate.controlapi.service.usage.ToolPricer;
import ru.agimate.controlapi.service.usage.ToolTariffBootstrap;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Квота поиска — единственный предел платного тула. Она не должна ни блокировать поиск нулевым
 * лимитом, ни дублировать существующую строку на каждом старте.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("WebSearchQuotaBootstrap — дневная квота поиска")
class WebSearchQuotaBootstrapTest {

    private static final String CONNECTOR = WebConnectorService.CONNECTOR_CODE;
    private static final String TOOL = WebToolService.SEARCH_TOOL;
    private static final int DAILY_LIMIT = 100;

    @Mock
    private UsageQuotaRepository quotaRepository;

    @Mock
    private ToolPricer toolPricer;

    @Mock
    private WebProperties webProperties;

    @InjectMocks
    private WebSearchQuotaBootstrap bootstrap;

    @Test
    @DisplayName("положительная цена создаёт одну квоту POINTS/DAY с лимитом dailyLimit × цена")
    void createsQuotaForPositivePrice() {
        givenPrice(Points.of(BigDecimal.ONE));
        when(quotaRepository.existsByResourceAndConnectorCodeAndToolNameAndWindowAndMetric(
                UsageResource.TOOL, CONNECTOR, TOOL, SlidingWindow.DAY, QuotaMetric.POINTS))
                .thenReturn(false);

        bootstrap.bootstrap(DAILY_LIMIT);

        UsageQuota quota = captureSaved();
        assertEquals(UsageResource.TOOL, quota.getResource());
        assertEquals(CONNECTOR, quota.getConnectorCode());
        assertEquals(TOOL, quota.getToolName());
        assertEquals(QuotaMetric.POINTS, quota.getMetric());
        assertEquals(SlidingWindow.DAY, quota.getWindow());
        assertEquals(100L, quota.getLimitAmount(), "100 × 1 очко = 100 очков в день");
    }

    @Test
    @DisplayName("нулевая цена — квота не создаётся")
    void skipsZeroPrice() {
        givenPrice(Points.ZERO);

        bootstrap.bootstrap(DAILY_LIMIT);

        verify(quotaRepository, never()).save(any());
    }

    @Test
    @DisplayName("отсутствующий тариф — квота не создаётся")
    void skipsMissingTariff() {
        when(toolPricer.toolPrice(CONNECTOR, TOOL))
                .thenReturn(new ToolPrice(Points.ZERO, PricingMode.FREE));

        bootstrap.bootstrap(DAILY_LIMIT);

        verify(quotaRepository, never()).save(any());
    }

    @Test
    @DisplayName("нулевой дневной лимит — квота не создаётся")
    void skipsZeroDailyLimit() {
        givenPrice(Points.of(BigDecimal.ONE));

        bootstrap.bootstrap(0);

        verify(quotaRepository, never()).save(any());
    }

    @Test
    @DisplayName("существующая квота не дублируется")
    void doesNotDuplicateExistingQuota() {
        givenPrice(Points.of(BigDecimal.ONE));
        when(quotaRepository.existsByResourceAndConnectorCodeAndToolNameAndWindowAndMetric(
                UsageResource.TOOL, CONNECTOR, TOOL, SlidingWindow.DAY, QuotaMetric.POINTS))
                .thenReturn(true);

        bootstrap.bootstrap(DAILY_LIMIT);

        verify(quotaRepository, never()).save(any());
    }

    @Test
    @DisplayName("гонка двух холодных стартов: конфликт уникального ключа не роняет ApplicationReadyEvent")
    void concurrentInsertIsTreatedAsCreated() {
        givenPrice(Points.of(BigDecimal.ONE));
        when(quotaRepository.existsByResourceAndConnectorCodeAndToolNameAndWindowAndMetric(
                UsageResource.TOOL, CONNECTOR, TOOL, SlidingWindow.DAY, QuotaMetric.POINTS))
                .thenReturn(false);
        when(quotaRepository.save(any()))
                .thenThrow(new DataIntegrityViolationException("uq_usage_quotas_key"));

        assertDoesNotThrow(() -> bootstrap.bootstrap(DAILY_LIMIT));
        verify(quotaRepository).save(any());
    }

    @Test
    @DisplayName("@Order ставит сид тарифов раньше расчёта квоты")
    void tariffSeedRunsBeforeQuota() throws NoSuchMethodException {
        Order tariff = ToolTariffBootstrap.class.getMethod("bootstrap").getAnnotation(Order.class);
        Order quota = WebSearchQuotaBootstrap.class.getMethod("bootstrap").getAnnotation(Order.class);

        assertNotNull(tariff, "сид тарифов должен быть упорядочен");
        assertNotNull(quota, "расчёт квоты должен быть упорядочен");
        assertTrue(tariff.value() < quota.value(),
                "квота не должна читать тариф, который ещё не засеян в этом запуске");
    }

    private void givenPrice(Points points) {
        when(toolPricer.toolPrice(CONNECTOR, TOOL))
                .thenReturn(new ToolPrice(points, PricingMode.ESTIMATE));
    }

    private UsageQuota captureSaved() {
        ArgumentCaptor<UsageQuota> saved = ArgumentCaptor.forClass(UsageQuota.class);
        verify(quotaRepository).save(saved.capture());
        return saved.getValue();
    }
}
