package ru.agimate.controlapi.service.llm.defaults;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.controller.manage.dto.llm.CreateModelDefaultRequest;
import ru.agimate.controlapi.controller.manage.dto.llm.ModelDefaultResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.UpdateModelDefaultRequest;
import ru.agimate.controlapi.database.entities.LlmModelDefaults;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.LlmModelDefaultsRepository;

import java.math.BigDecimal;
import java.util.List;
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

@DisplayName("ModelDefaultsService: ручная правка курируемого фолбэка")
class ModelDefaultsServiceTest {

    private static final UUID ROW_ID = UUID.randomUUID();
    private static final Pageable PAGEABLE = PageRequest.of(0, 20, Sort.by("model"));
    private static final LlmModelDefaultsSeedEntry SHIPPED = LlmModelDefaultsSeed.load().getFirst();

    private final LlmModelDefaultsRepository repository = mock(LlmModelDefaultsRepository.class);
    private final ModelDefaultsService service = new ModelDefaultsService(repository);

    @Test
    @DisplayName("список помечает строки, которые знает поставочный снапшот")
    void listMarksSeededRows() {
        LlmModelDefaults seeded = row(SHIPPED.model());
        LlmModelDefaults foreign = row("acme/private-model");
        when(repository.findAllByModelContainingIgnoreCase("", PAGEABLE))
                .thenReturn(new PageImpl<>(List.of(seeded, foreign), PAGEABLE, 2));

        Page<ModelDefaultResponse> page = service.list(null, PAGEABLE);

        assertTrue(page.getContent().get(0).seeded());
        assertFalse(page.getContent().get(1).seeded());
    }

    @Test
    @DisplayName("вторая строка на ту же модель отклоняется")
    void createRejectsDuplicateModel() {
        when(repository.findByModel("acme/private-model"))
                .thenReturn(Optional.of(row("acme/private-model")));

        assertThrows(ConflictStatusException.class, () -> service.create(request("acme/private-model",
                new BigDecimal("100"), new BigDecimal("200"))));
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("новая строка сохраняется ручной, с ценами в очках")
    void createMarksRowManual() {
        when(repository.findByModel("acme/private-model")).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ModelDefaultResponse response = service.create(request("acme/private-model",
                new BigDecimal("100"), new BigDecimal("200")));

        assertEquals("acme/private-model", response.model());
        assertEquals(new BigDecimal("100"), response.inputPointsPerMtok());
        assertEquals(new BigDecimal("200"), response.outputPointsPerMtok());
        assertNull(response.cacheReadPointsPerMtok());
        assertTrue(response.manual());
        assertFalse(response.seeded());
    }

    @Test
    @DisplayName("правка заменяет поля и помечает строку ручной, снимая при пустых ценах MANUAL")
    void updateReplacesFields() {
        LlmModelDefaults row = row(SHIPPED.model());
        when(repository.findById(ROW_ID)).thenReturn(Optional.of(row));
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ModelDefaultResponse priced = service.update(ROW_ID, update(new BigDecimal("5")));

        assertTrue(priced.manual());
        assertEquals(new BigDecimal("5"), priced.callPoints());
        assertEquals(PriceOrigin.MANUAL, row.getPriceOrigin());

        ModelDefaultResponse freed = service.update(ROW_ID, update(null));

        assertNull(freed.callPoints());
        assertNull(row.getPriceOrigin());
    }

    @Test
    @DisplayName("сброс возвращает строку из поставочного снапшота и снимает метку")
    void resetRestoresShippedRow() {
        LlmModelDefaults row = row(SHIPPED.model());
        row.setManual(true);
        row.setDisplayName("Hand name");
        when(repository.findById(ROW_ID)).thenReturn(Optional.of(row));
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ModelDefaultResponse response = service.reset(ROW_ID);

        assertEquals(SHIPPED.displayName(), response.displayName());
        assertEquals(SHIPPED.contextWindow(), response.contextWindow());
        assertEquals(SHIPPED.inputModalities(), response.inputModalities());
        assertFalse(response.manual());
        assertEquals(SHIPPED.hasPrice() ? PriceOrigin.SEED : null, row.getPriceOrigin());
    }

    @Test
    @DisplayName("сброс перебивает ручные цены строки, помеченной MANUAL")
    void resetOverridesManualPrices() {
        LlmModelDefaults row = row(SHIPPED.model());
        row.setManual(true);
        row.setPriceOrigin(PriceOrigin.MANUAL);
        row.setInputPointsPerMtok(new BigDecimal("999"));
        row.setCallPoints(new BigDecimal("999"));
        when(repository.findById(ROW_ID)).thenReturn(Optional.of(row));
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        LlmModelDefaults expected = LlmModelDefaultsBootstrap.apply(
                LlmModelDefaults.builder().model(SHIPPED.model()).build(), SHIPPED);

        service.reset(ROW_ID);

        assertEquals(expected.getInputPointsPerMtok(), row.getInputPointsPerMtok());
        assertEquals(expected.getOutputPointsPerMtok(), row.getOutputPointsPerMtok());
        assertEquals(expected.getCacheReadPointsPerMtok(), row.getCacheReadPointsPerMtok());
        assertEquals(expected.getCacheWritePointsPerMtok(), row.getCacheWritePointsPerMtok());
        assertEquals(expected.getCallPoints(), row.getCallPoints());
        assertEquals(expected.getPriceOrigin(), row.getPriceOrigin());
        assertFalse(row.isManual());
    }

    @Test
    @DisplayName("сброс модели вне снапшота — 404: восстанавливать нечего")
    void resetOfUnshippedModelIsNotFound() {
        LlmModelDefaults row = row("acme/private-model");
        when(repository.findById(ROW_ID)).thenReturn(Optional.of(row));

        assertThrows(NotFoundStatusException.class, () -> service.reset(ROW_ID));
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("удаление убирает строку")
    void deleteRemovesRow() {
        LlmModelDefaults row = row("acme/private-model");
        when(repository.findById(ROW_ID)).thenReturn(Optional.of(row));

        service.delete(ROW_ID);

        verify(repository).delete(row);
    }

    private static LlmModelDefaults row(String model) {
        return LlmModelDefaults.builder()
                .id(ROW_ID)
                .model(model)
                .displayName("Model")
                .contextWindow(1000)
                .build();
    }

    private static CreateModelDefaultRequest request(String model, BigDecimal input, BigDecimal output) {
        return new CreateModelDefaultRequest(model, "Private model", 1000, 100,
                List.of("text"), List.of("text"), List.of("tools"), input, output,
                null, null, null);
    }

    private static UpdateModelDefaultRequest update(BigDecimal callPoints) {
        return new UpdateModelDefaultRequest("Model", 1000, 100, List.of("text"), List.of("text"),
                List.of("tools"), null, null, null, null, callPoints);
    }
}
