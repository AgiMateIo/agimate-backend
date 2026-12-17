package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.controller.manage.dto.usage.ModelPriceResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateModelPriceRequest;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.LlmProviderModel;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.repositories.LlmProviderModelRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.service.SystemSkillBootstrap;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("ModelPriceService: прайс-лист моделей для админки")
class ModelPriceServiceTest {

    private static final UUID PROVIDER_ID = UUID.randomUUID();
    private static final UUID MODEL_ROW_ID = UUID.randomUUID();
    private static final String MODEL = "gpt-test";
    private static final Pageable PAGEABLE = PageRequest.of(0, 20, Sort.by("model"));

    private final LlmProviderModelRepository modelRepository = mock(LlmProviderModelRepository.class);
    private final LlmProviderRepository providerRepository = mock(LlmProviderRepository.class);
    private final LlmPricer pricer = mock(LlmPricer.class);

    private final ModelPriceService service =
            new ModelPriceService(modelRepository, providerRepository, pricer);

    private static final LlmPriceDetail PRICE = new LlmPriceDetail(
            new LlmPriceDetail.RatedPrice(new BigDecimal("100.000000"), PriceSource.SEED),
            new LlmPriceDetail.RatedPrice(new BigDecimal("200.000000"), PriceSource.SEED),
            new LlmPriceDetail.RatedPrice(BigDecimal.ZERO, PriceSource.NONE),
            new LlmPriceDetail.RatedPrice(BigDecimal.ZERO, PriceSource.NONE),
            new LlmPriceDetail.RatedPrice(BigDecimal.ZERO, PriceSource.NONE),
            PricingMode.ESTIMATE);

    @Test
    @DisplayName("список отдаёт имя провайдера и источник каждого поля")
    void listMapsProviderAndSources() {
        when(providerRepository.findById(PROVIDER_ID)).thenReturn(Optional.of(platformProvider()));
        when(modelRepository.findAllByLlmProviderIdInAndModelContainingIgnoreCase(
                List.of(PROVIDER_ID), "", PAGEABLE))
                .thenReturn(new PageImpl<>(List.of(modelRow()), PAGEABLE, 1));
        when(pricer.detailsFor(any())).thenReturn(Map.of(MODEL_ROW_ID, PRICE));

        Page<ModelPriceResponse> result = service.list(PROVIDER_ID, null, PAGEABLE);

        ModelPriceResponse response = result.getContent().get(0);
        assertEquals("Platform provider", response.providerName());
        assertEquals(PriceSource.SEED, response.inputPointsPerMtok().source());
        assertEquals(PriceSource.NONE, response.callPoints().source());
        assertFalse(response.manual());
        assertNull(response.contextWindow());
        verify(pricer).detailsFor(any());
        verify(pricer, never()).detail(any(), any());
    }

    @Test
    @DisplayName("строка прайс-листа несёт возможности модели из реестра")
    void listCarriesModelCapabilities() {
        LlmProviderModel row = modelRow();
        row.setContextWindow(1_048_576);
        row.setMaxOutputTokens(8192);
        row.setInputModalities(List.of("text", "image"));
        row.setOutputModalities(List.of("text", "image"));
        row.setSupportedParameters(List.of("tools", "temperature"));
        when(providerRepository.findById(PROVIDER_ID)).thenReturn(Optional.of(platformProvider()));
        when(modelRepository.findAllByLlmProviderIdInAndModelContainingIgnoreCase(
                List.of(PROVIDER_ID), "", PAGEABLE))
                .thenReturn(new PageImpl<>(List.of(row), PAGEABLE, 1));
        when(pricer.detailsFor(any())).thenReturn(Map.of(MODEL_ROW_ID, PRICE));

        ModelPriceResponse response = service.list(PROVIDER_ID, null, PAGEABLE).getContent().get(0);

        assertEquals(1_048_576, response.contextWindow());
        assertEquals(8192, response.maxOutputTokens());
        assertEquals(List.of("text", "image"), response.inputModalities());
        assertEquals(List.of("text", "image"), response.outputModalities());
        assertEquals(List.of("tools", "temperature"), response.supportedParameters());
    }

    @Test
    @DisplayName("без providerId список идёт по всем платформенным провайдерам, поиск обрезается")
    void listWithoutProviderSearchesAllPlatformModels() {
        when(providerRepository.findAllByUserIdOrderByCreatedAtDesc(SystemSkillBootstrap.SYSTEM_USER_ID))
                .thenReturn(List.of(platformProvider()));
        when(modelRepository.findAllByLlmProviderIdInAndModelContainingIgnoreCase(
                List.of(PROVIDER_ID), "gpt", PAGEABLE))
                .thenReturn(new PageImpl<>(List.of(modelRow()), PAGEABLE, 1));
        when(pricer.detailsFor(any())).thenReturn(Map.of(MODEL_ROW_ID, PRICE));

        ModelPriceResponse response = service.list(null, "  gpt ", PAGEABLE).getContent().get(0);

        assertEquals(MODEL, response.model());
    }

    @Test
    @DisplayName("страница из нескольких строк: один вызов detailsFor, цена берётся по каждой строке")
    void listCallsDetailsForOnceForWholePage() {
        UUID secondRowId = UUID.randomUUID();
        LlmProviderModel first = modelRow();
        LlmProviderModel second = LlmProviderModel.builder()
                .id(secondRowId).llmProviderId(PROVIDER_ID).model("gpt-other").build();
        LlmPriceDetail secondPrice = new LlmPriceDetail(
                new LlmPriceDetail.RatedPrice(new BigDecimal("777.000000"), PriceSource.PROVIDER),
                new LlmPriceDetail.RatedPrice(BigDecimal.ZERO, PriceSource.NONE),
                new LlmPriceDetail.RatedPrice(BigDecimal.ZERO, PriceSource.NONE),
                new LlmPriceDetail.RatedPrice(BigDecimal.ZERO, PriceSource.NONE),
                new LlmPriceDetail.RatedPrice(BigDecimal.ZERO, PriceSource.NONE),
                PricingMode.ESTIMATE);
        Page<LlmProviderModel> page = new PageImpl<>(List.of(first, second), PAGEABLE, 2);
        when(providerRepository.findById(PROVIDER_ID)).thenReturn(Optional.of(platformProvider()));
        when(modelRepository.findAllByLlmProviderIdInAndModelContainingIgnoreCase(
                List.of(PROVIDER_ID), "", PAGEABLE)).thenReturn(page);
        when(pricer.detailsFor(List.of(first, second))).thenReturn(Map.of(MODEL_ROW_ID, PRICE, secondRowId, secondPrice));

        List<ModelPriceResponse> result = service.list(PROVIDER_ID, null, PAGEABLE).getContent();

        assertEquals(2, result.size());
        assertEquals(PriceSource.SEED, result.get(0).inputPointsPerMtok().source());
        assertEquals(new BigDecimal("777.000000"), result.get(1).inputPointsPerMtok().value());
        assertEquals(PriceSource.PROVIDER, result.get(1).inputPointsPerMtok().source());
        verify(pricer, org.mockito.Mockito.times(1)).detailsFor(any());
    }

    @Test
    @DisplayName("пустая страница: detailsFor не вызывается")
    void emptyPageSkipsPricing() {
        when(providerRepository.findById(PROVIDER_ID)).thenReturn(Optional.of(platformProvider()));
        when(modelRepository.findAllByLlmProviderIdInAndModelContainingIgnoreCase(
                List.of(PROVIDER_ID), "", PAGEABLE)).thenReturn(Page.empty(PAGEABLE));

        Page<ModelPriceResponse> result = service.list(PROVIDER_ID, null, PAGEABLE);

        assertTrue(result.isEmpty());
        verify(pricer, never()).detailsFor(any());
    }

    @Test
    @DisplayName("чужой BYOK-провайдер не входит в прайс-лист оператора")
    void userOwnedProviderIsNotFound() {
        when(providerRepository.findById(PROVIDER_ID))
                .thenReturn(Optional.of(provider(UUID.randomUUID())));

        assertThrows(NotFoundStatusException.class, () -> service.list(PROVIDER_ID, null, PAGEABLE));
    }

    @Test
    @DisplayName("правка заменяет все пять полей и помечает цену ручной")
    void updateReplacesManualPrices() {
        LlmProviderModel row = modelRow();
        when(modelRepository.findById(MODEL_ROW_ID)).thenReturn(Optional.of(row));
        when(providerRepository.findById(PROVIDER_ID)).thenReturn(Optional.of(platformProvider()));
        when(pricer.detail(PROVIDER_ID, MODEL)).thenReturn(PRICE);

        service.update(PROVIDER_ID, MODEL_ROW_ID, new UpdateModelPriceRequest(
                new BigDecimal("1000"), null, null, null, new BigDecimal("5")));

        assertEquals(new BigDecimal("1000"), row.getInputPointsPerMtok());
        assertNull(row.getOutputPointsPerMtok());
        assertNull(row.getCacheReadPointsPerMtok());
        assertNull(row.getCacheWritePointsPerMtok());
        assertEquals(new BigDecimal("5"), row.getCallPoints());
        assertEquals(PriceOrigin.MANUAL, row.getPriceOrigin());
        verify(modelRepository).save(row);
    }

    @Test
    @DisplayName("правка без единой цены отклоняется: сброс — отдельная операция")
    void updateWithoutAnyPriceIsRejected() {
        UpdateModelPriceRequest empty = new UpdateModelPriceRequest(null, null, null, null, null);

        assertThrows(BadRequestStatusException.class, () -> service.update(PROVIDER_ID, MODEL_ROW_ID, empty));
        verify(modelRepository, never()).save(any());
    }

    @Test
    @DisplayName("строку нельзя править или сбрасывать через чужого провайдера")
    void rowMustBelongToTheProviderInThePath() {
        when(modelRepository.findById(MODEL_ROW_ID)).thenReturn(Optional.of(modelRow()));
        UUID otherProvider = UUID.randomUUID();
        UpdateModelPriceRequest request =
                new UpdateModelPriceRequest(new BigDecimal("1"), null, null, null, null);

        assertThrows(NotFoundStatusException.class,
                () -> service.update(otherProvider, MODEL_ROW_ID, request));
        assertThrows(NotFoundStatusException.class,
                () -> service.reset(otherProvider, MODEL_ROW_ID));
        verify(modelRepository, never()).save(any());
    }

    @Test
    @DisplayName("сброс возвращает цены провайдера из сохранённого листинга")
    void resetRestoresProviderPrices() {
        LlmProviderModel row = modelRow();
        row.setRawMetadata(Map.of("pricing", Map.of(
                "prompt", "0.000001",
                "completion", "0.000002",
                "request", "0.01")));
        row.setPriceOrigin(PriceOrigin.MANUAL);
        when(modelRepository.findById(MODEL_ROW_ID)).thenReturn(Optional.of(row));
        when(providerRepository.findById(PROVIDER_ID)).thenReturn(Optional.of(platformProvider()));
        when(pricer.detail(PROVIDER_ID, MODEL)).thenReturn(PRICE);

        service.reset(PROVIDER_ID, MODEL_ROW_ID);

        assertEquals(new BigDecimal("100.000000"), row.getInputPointsPerMtok());
        assertEquals(new BigDecimal("200.000000"), row.getOutputPointsPerMtok());
        assertNull(row.getCacheReadPointsPerMtok());
        assertEquals(new BigDecimal("1.000000"), row.getCallPoints());
        assertEquals(PriceOrigin.PROVIDER, row.getPriceOrigin());
        verify(modelRepository).save(row);
    }

    @Test
    @DisplayName("сброс без цен в метаданных оставляет поля пустыми и снимает метку")
    void resetWithoutReportedPricesClearsRow() {
        LlmProviderModel row = modelRow();
        when(modelRepository.findById(MODEL_ROW_ID)).thenReturn(Optional.of(row));
        when(providerRepository.findById(PROVIDER_ID)).thenReturn(Optional.of(platformProvider()));
        when(pricer.detail(PROVIDER_ID, MODEL)).thenReturn(PRICE);

        service.reset(PROVIDER_ID, MODEL_ROW_ID);

        assertNull(row.getInputPointsPerMtok());
        assertNull(row.getCallPoints());
        assertNull(row.getPriceOrigin());
    }

    private static LlmProviderModel modelRow() {
        return LlmProviderModel.builder()
                .id(MODEL_ROW_ID)
                .llmProviderId(PROVIDER_ID)
                .model(MODEL)
                .displayName("GPT Test")
                .build();
    }

    private static LlmProvider platformProvider() {
        return provider(SystemSkillBootstrap.SYSTEM_USER_ID);
    }

    private static LlmProvider provider(UUID userId) {
        return LlmProvider.builder()
                .id(PROVIDER_ID)
                .userId(userId)
                .name("Platform provider")
                .build();
    }
}
