package ru.agimate.controlapi.service.llm.defaults;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.LlmModelDefaults;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.LlmModelDefaultsRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Перевод снапшота с INSERT-блока миграции на сид менял ровно одно поведение: обновление теперь
 * доезжает до уже засеянной инсталляции. Тесты стерегут и это, и то, чего менять не хотели —
 * записи вне файла и лишние UPDATE'ы на каждом старте.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("LlmModelDefaultsBootstrap — сид фолбэка возможностей")
class LlmModelDefaultsBootstrapTest {

    private static final List<LlmModelDefaultsSeedEntry> SEED = LlmModelDefaultsSeed.load();
    private static final String PRICED_MODEL = "fixture/priced";

    @Mock
    private LlmModelDefaultsRepository modelDefaultsRepository;

    @InjectMocks
    private LlmModelDefaultsBootstrap bootstrap;

    @SuppressWarnings("unchecked")
    private List<LlmModelDefaults> captureSaved() {
        ArgumentCaptor<List<LlmModelDefaults>> saved = ArgumentCaptor.forClass(List.class);
        verify(modelDefaultsRepository).saveAll(saved.capture());
        return saved.getValue();
    }

    @Test
    @DisplayName("на пустой базе записывается весь снапшот")
    void seedsEverythingOnEmptyDatabase() {
        when(modelDefaultsRepository.findAll()).thenReturn(List.of());

        bootstrap.bootstrap();

        List<LlmModelDefaults> saved = captureSaved();
        assertEquals(SEED.size(), saved.size());
        assertEquals(SEED.stream().map(LlmModelDefaultsSeedEntry::model).toList(),
                saved.stream().map(LlmModelDefaults::getModel).toList());
    }

    @Test
    @DisplayName("протухшая строка обновляется — ради этого сид и заменил INSERT в миграции")
    void refreshesStaleRow() {
        LlmModelDefaultsSeedEntry seeded = SEED.getFirst();
        LlmModelDefaults stale = LlmModelDefaults.builder()
                .id(UUID.randomUUID())
                .model(seeded.model())
                .displayName("Old name")
                .contextWindow(1)
                .build();
        when(modelDefaultsRepository.findAll()).thenReturn(List.of(stale));

        bootstrap.bootstrap();

        assertEquals(seeded.displayName(), stale.getDisplayName());
        assertEquals(seeded.contextWindow(), stale.getContextWindow());
        assertEquals(seeded.inputModalities(), stale.getInputModalities());
        assertEquals(seeded.supportedParameters(), stale.getSupportedParameters());
        assertTrue(captureSaved().contains(stale));
    }

    @Test
    @DisplayName("совпадающая строка не переписывается")
    void skipsUnchangedRow() {
        LlmModelDefaultsSeedEntry seeded = SEED.getFirst();
        // apply, not a hand-built copy: the snapshot now carries prices, and a row missing them is
        // a difference the bootstrap must write back.
        LlmModelDefaults same = LlmModelDefaultsBootstrap.apply(
                LlmModelDefaults.builder().id(UUID.randomUUID()).model(seeded.model()).build(), seeded);
        when(modelDefaultsRepository.findAll()).thenReturn(List.of(same));

        bootstrap.bootstrap();

        List<LlmModelDefaults> saved = captureSaved();
        assertEquals(SEED.size() - 1, saved.size(), "запись без изменений не должна попадать в UPDATE");
        assertTrue(saved.stream().noneMatch(row -> row.getModel().equals(seeded.model())));
    }

    @Test
    @DisplayName("строка, помеченная ручной, не трогается — ни возможности, ни цены")
    void skipsManualRow() {
        LlmModelDefaultsSeedEntry seeded = SEED.getFirst();
        LlmModelDefaults manual = LlmModelDefaults.builder()
                .id(UUID.randomUUID())
                .model(seeded.model())
                .displayName("Hand name")
                .contextWindow(42)
                .manual(true)
                .build();
        when(modelDefaultsRepository.findAll()).thenReturn(List.of(manual));

        bootstrap.bootstrap();

        assertEquals("Hand name", manual.getDisplayName());
        assertEquals(42, manual.getContextWindow());
        assertTrue(captureSaved().stream().noneMatch(row -> row.getModel().equals(seeded.model())),
                "правка из админки не должна перезаписываться сидом");
    }

    @Test
    @DisplayName("строка вне снапшота не трогается")
    void leavesForeignRowAlone() {
        LlmModelDefaults foreign = LlmModelDefaults.builder()
                .id(UUID.randomUUID())
                .model("acme/private-model")
                .displayName("Hand-added")
                .build();
        when(modelDefaultsRepository.findAll()).thenReturn(List.of(foreign));

        bootstrap.bootstrap();

        assertEquals("Hand-added", foreign.getDisplayName());
        assertTrue(captureSaved().stream().noneMatch(row -> row.getModel().equals("acme/private-model")));
    }

    @Test
    @DisplayName("цены сида переводятся из USD за миллион токенов в очки (×100)")
    void convertsSeedPricesIntoPoints() {
        LlmModelDefaults row = LlmModelDefaultsBootstrap.apply(
                LlmModelDefaults.builder().model(PRICED_MODEL).build(), pricedEntry());

        assertEquals(new BigDecimal("300.000000"), row.getInputPointsPerMtok());
        assertEquals(new BigDecimal("1500.000000"), row.getOutputPointsPerMtok());
        assertEquals(new BigDecimal("30.000000"), row.getCacheReadPointsPerMtok());
        assertEquals(new BigDecimal("375.000000"), row.getCacheWritePointsPerMtok());
        assertEquals(new BigDecimal("2.000000"), row.getCallPoints());
        assertEquals(PriceOrigin.SEED, row.getPriceOrigin());
    }

    @Test
    @DisplayName("цена изменилась только в сиде — строка перезаписывается (300 → 400 очков)")
    void priceOnlyDivergenceRefreshesRow() {
        // 4 USD/Mtok × 100 = 400 points — the non-price fields are already identical, so only the
        // price comparison can bring the row into the UPDATE.
        LlmModelDefaultsSeedEntry entry = new LlmModelDefaultsSeedEntry(
                PRICED_MODEL, "Priced", 128000, 4096, List.of("text"), List.of("text"),
                List.of("tools"), new BigDecimal("4"), null, null, null, null);
        LlmModelDefaults row = LlmModelDefaults.builder()
                .id(UUID.randomUUID())
                .model(entry.model())
                .displayName(entry.displayName())
                .contextWindow(entry.contextWindow())
                .maxOutputTokens(entry.maxOutputTokens())
                .inputModalities(entry.inputModalities())
                .outputModalities(entry.outputModalities())
                .supportedParameters(entry.supportedParameters())
                .inputPointsPerMtok(new BigDecimal("300.000000"))
                .priceOrigin(PriceOrigin.SEED)
                .build();
        when(modelDefaultsRepository.findAll()).thenReturn(List.of(row));

        bootstrap.bootstrap(List.of(entry));

        assertEquals(new BigDecimal("400.000000"), row.getInputPointsPerMtok());
        assertTrue(captureSaved().contains(row), "расхождение только в цене должно дойти до saveAll");
    }

    @Test
    @DisplayName("цена строки MANUAL не перезаписывается, неценовые поля обновляются")
    void keepsManualPrices() {
        LlmModelDefaults row = LlmModelDefaults.builder()
                .model(PRICED_MODEL)
                .displayName("Old name")
                .inputPointsPerMtok(new BigDecimal("42.000000"))
                .priceOrigin(PriceOrigin.MANUAL)
                .build();

        LlmModelDefaultsBootstrap.apply(row, pricedEntry());

        assertEquals(new BigDecimal("42.000000"), row.getInputPointsPerMtok(),
                "ручная цена — не повод её перетирать сидом");
        assertNull(row.getOutputPointsPerMtok(), "сид не должен дописывать цены в MANUAL-строку");
        assertEquals(PriceOrigin.MANUAL, row.getPriceOrigin());
        assertEquals(pricedEntry().displayName(), row.getDisplayName(),
                "неценовые поля сид обновляет и у MANUAL-строки");
    }

    @Test
    @DisplayName("расхождение только в цене не трогает MANUAL-строку")
    void manualPriceDoesNotMakeRowStale() {
        LlmModelDefaultsSeedEntry entry = pricedEntry();
        LlmModelDefaults row = LlmModelDefaults.builder()
                .model(entry.model())
                .displayName(entry.displayName())
                .contextWindow(entry.contextWindow())
                .maxOutputTokens(entry.maxOutputTokens())
                .inputModalities(entry.inputModalities())
                .outputModalities(entry.outputModalities())
                .supportedParameters(entry.supportedParameters())
                .inputPointsPerMtok(new BigDecimal("42.000000"))
                .priceOrigin(PriceOrigin.MANUAL)
                .build();

        assertFalse(LlmModelDefaultsBootstrap.differs(row, entry),
                "цены MANUAL не участвуют в сравнении — иначе каждый старт писал бы UPDATE");
    }

    @Test
    @DisplayName("запись сида без цен не стирает уже известную цену")
    void entryWithoutPricesLeavesPricesAlone() {
        LlmModelDefaultsSeedEntry entry = new LlmModelDefaultsSeedEntry(
                "bare/model", "Bare", null, null, null, null, null, null, null, null, null, null);
        LlmModelDefaults row = LlmModelDefaults.builder()
                .model(entry.model())
                .displayName(entry.displayName())
                .inputPointsPerMtok(new BigDecimal("7.000000"))
                .priceOrigin(PriceOrigin.SEED)
                .build();

        assertFalse(LlmModelDefaultsBootstrap.differs(row, entry));

        LlmModelDefaultsBootstrap.apply(row, entry);

        assertEquals(new BigDecimal("7.000000"), row.getInputPointsPerMtok());
        assertEquals(PriceOrigin.SEED, row.getPriceOrigin());
    }

    private static LlmModelDefaultsSeedEntry pricedEntry() {
        return new LlmModelDefaultsSeedEntry(PRICED_MODEL, "Priced", 128000, 4096,
                List.of("text"), List.of("text"), List.of("tools"),
                new BigDecimal("3"), new BigDecimal("15"), new BigDecimal("0.3"),
                new BigDecimal("3.75"), new BigDecimal("0.02"));
    }
}
