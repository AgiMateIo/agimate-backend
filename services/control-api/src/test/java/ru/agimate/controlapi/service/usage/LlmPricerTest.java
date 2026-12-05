package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.entities.LlmModelDefaults;
import ru.agimate.controlapi.database.entities.LlmProviderModel;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.repositories.LlmModelDefaultsRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderModelRepository;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("LlmPricer: слияние цен по полю и режим оценки")
class LlmPricerTest {

    private static final UUID PROVIDER_ID = UUID.randomUUID();
    private static final String MODEL = "gpt-test";

    private final LlmProviderModelRepository providerModelRepository = mock(LlmProviderModelRepository.class);
    private final LlmModelDefaultsRepository defaultsRepository = mock(LlmModelDefaultsRepository.class);

    private UsageProperties properties;
    private LlmPricer pricer;

    @BeforeEach
    void setUp() {
        properties = new UsageProperties();
        pricer = new LlmPricer(providerModelRepository, defaultsRepository, properties);
    }

    @Test
    @DisplayName("провайдерская цена побеждает по полю, пустые поля берутся из defaults")
    void mergesPerField() {
        when(providerModelRepository.findByLlmProviderIdAndModel(PROVIDER_ID, MODEL)).thenReturn(Optional.of(
                LlmProviderModel.builder()
                        .inputPointsPerMtok(new BigDecimal("500"))
                        .outputPointsPerMtok(new BigDecimal("2000"))
                        .build()));
        when(defaultsRepository.findByModel(MODEL)).thenReturn(Optional.of(
                LlmModelDefaults.builder()
                        .inputPointsPerMtok(new BigDecimal("100"))
                        .outputPointsPerMtok(new BigDecimal("200"))
                        .cacheReadPointsPerMtok(new BigDecimal("30"))
                        .cacheWritePointsPerMtok(new BigDecimal("300"))
                        .build()));

        LlmPrice price = pricer.llmPrice(PROVIDER_ID, MODEL);

        assertEquals(new BigDecimal("500"), price.inputPointsPerMtok());
        assertEquals(new BigDecimal("2000"), price.outputPointsPerMtok());
        assertEquals(new BigDecimal("30"), price.cacheReadPointsPerMtok());
        assertEquals(new BigDecimal("300"), price.cacheWritePointsPerMtok());
        assertEquals(PricingMode.ESTIMATE, price.mode());
    }

    @Test
    @DisplayName("поле, которого нет ни у провайдера, ни в defaults, добирается из fallback")
    void fillsMissingFieldFromFallback() {
        when(providerModelRepository.findByLlmProviderIdAndModel(PROVIDER_ID, MODEL)).thenReturn(Optional.of(
                LlmProviderModel.builder()
                        .inputPointsPerMtok(new BigDecimal("500"))
                        .build()));
        when(defaultsRepository.findByModel(MODEL)).thenReturn(Optional.of(
                LlmModelDefaults.builder()
                        .outputPointsPerMtok(new BigDecimal("200"))
                        .build()));

        LlmPrice price = pricer.llmPrice(PROVIDER_ID, MODEL);

        assertEquals(new BigDecimal("500"), price.inputPointsPerMtok());
        assertEquals(new BigDecimal("200"), price.outputPointsPerMtok());
        assertEquals(properties.getCacheReadPointsPerMtok(), price.cacheReadPointsPerMtok());
        assertEquals(properties.getCacheWritePointsPerMtok(), price.cacheWritePointsPerMtok());
        assertEquals(PricingMode.ESTIMATE_FALLBACK, price.mode());
    }

    @Test
    @DisplayName("неизвестная модель — полностью fallback и ESTIMATE_FALLBACK")
    void unknownModelUsesFallback() {
        when(providerModelRepository.findByLlmProviderIdAndModel(PROVIDER_ID, MODEL)).thenReturn(Optional.empty());
        when(defaultsRepository.findByModel(MODEL)).thenReturn(Optional.empty());

        LlmPrice price = pricer.llmPrice(PROVIDER_ID, MODEL);

        assertEquals(properties.getInputPointsPerMtok(), price.inputPointsPerMtok());
        assertEquals(properties.getOutputPointsPerMtok(), price.outputPointsPerMtok());
        assertEquals(properties.getCacheReadPointsPerMtok(), price.cacheReadPointsPerMtok());
        assertEquals(properties.getCacheWritePointsPerMtok(), price.cacheWritePointsPerMtok());
        assertEquals(PricingMode.ESTIMATE_FALLBACK, price.mode());
    }

    @Test
    @DisplayName("нулевой fallback не переводит известную модель в ESTIMATE_FALLBACK")
    void zeroFallbackKeepsEstimate() {
        properties.setCacheReadPointsPerMtok(BigDecimal.ZERO);
        properties.setCacheWritePointsPerMtok(BigDecimal.ZERO);
        when(providerModelRepository.findByLlmProviderIdAndModel(PROVIDER_ID, MODEL)).thenReturn(Optional.of(
                LlmProviderModel.builder()
                        .inputPointsPerMtok(new BigDecimal("100"))
                        .outputPointsPerMtok(new BigDecimal("200"))
                        .build()));
        when(defaultsRepository.findByModel(MODEL)).thenReturn(Optional.empty());

        LlmPrice price = pricer.llmPrice(PROVIDER_ID, MODEL);

        assertEquals(PricingMode.ESTIMATE, price.mode());
    }

    @Test
    @DisplayName("четыре статьи складываются без промежуточного округления и округляются один раз")
    void roundsOnceForAllTokenClasses() {
        BigDecimal perToken = new BigDecimal("0.4");
        when(providerModelRepository.findByLlmProviderIdAndModel(PROVIDER_ID, MODEL)).thenReturn(Optional.of(
                LlmProviderModel.builder()
                        .inputPointsPerMtok(perToken)
                        .outputPointsPerMtok(perToken)
                        .cacheReadPointsPerMtok(perToken)
                        .cacheWritePointsPerMtok(perToken)
                        .build()));
        when(defaultsRepository.findByModel(MODEL)).thenReturn(Optional.empty());

        Points points = pricer.llmPrice(PROVIDER_ID, MODEL).pointsFor(1, 1, 1, 1);

        assertEquals(new BigDecimal("0.000002"), points.toBigDecimal());
    }

    @Test
    @DisplayName("плоская цена вызова добавляется один раз при нулевых токеновых ставках")
    void addsFlatCallPriceOnce() {
        when(providerModelRepository.findByLlmProviderIdAndModel(PROVIDER_ID, MODEL)).thenReturn(Optional.of(
                LlmProviderModel.builder()
                        .inputPointsPerMtok(BigDecimal.ZERO)
                        .outputPointsPerMtok(BigDecimal.ZERO)
                        .cacheReadPointsPerMtok(BigDecimal.ZERO)
                        .cacheWritePointsPerMtok(BigDecimal.ZERO)
                        .callPoints(new BigDecimal("50"))
                        .build()));
        when(defaultsRepository.findByModel(MODEL)).thenReturn(Optional.empty());

        LlmPrice price = pricer.llmPrice(PROVIDER_ID, MODEL);

        assertEquals(new BigDecimal("50.000000"),
                price.pointsFor(1000, 1000, 0, 0).toBigDecimal());
        assertEquals(PricingMode.ESTIMATE, price.mode());
    }

    @Test
    @DisplayName("detail называет источник каждого поля: MANUAL, SEED, FALLBACK, NONE")
    void detailReportsFieldSources() {
        when(providerModelRepository.findByLlmProviderIdAndModel(PROVIDER_ID, MODEL)).thenReturn(Optional.of(
                LlmProviderModel.builder()
                        .inputPointsPerMtok(new BigDecimal("500"))
                        .priceOrigin(PriceOrigin.MANUAL)
                        .build()));
        when(defaultsRepository.findByModel(MODEL)).thenReturn(Optional.of(
                LlmModelDefaults.builder()
                        .outputPointsPerMtok(new BigDecimal("200"))
                        .priceOrigin(PriceOrigin.SEED)
                        .build()));

        LlmPriceDetail detail = pricer.detail(PROVIDER_ID, MODEL);

        assertEquals(new LlmPriceDetail.RatedPrice(new BigDecimal("500"), PriceSource.MANUAL),
                detail.input());
        assertEquals(new LlmPriceDetail.RatedPrice(new BigDecimal("200"), PriceSource.SEED),
                detail.output());
        assertEquals(PriceSource.FALLBACK, detail.cacheRead().source());
        assertEquals(PriceSource.FALLBACK, detail.cacheWrite().source());
        assertEquals(new BigDecimal("0"), detail.call().value());
        assertEquals(PriceSource.NONE, detail.call().source());
    }

    @Test
    @DisplayName("цена, найденная у провайдера, помечается PROVIDER, если она не ручная")
    void providerPriceWithoutManualOriginIsProviderSourced() {
        when(providerModelRepository.findByLlmProviderIdAndModel(PROVIDER_ID, MODEL)).thenReturn(Optional.of(
                LlmProviderModel.builder()
                        .inputPointsPerMtok(new BigDecimal("500"))
                        .priceOrigin(PriceOrigin.PROVIDER)
                        .build()));
        when(defaultsRepository.findByModel(MODEL)).thenReturn(Optional.empty());

        LlmPriceDetail detail = pricer.detail(PROVIDER_ID, MODEL);

        assertEquals(PriceSource.PROVIDER, detail.input().source());
    }
}
