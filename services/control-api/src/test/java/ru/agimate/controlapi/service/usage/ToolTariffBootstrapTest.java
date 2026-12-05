package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import ru.agimate.controlapi.connectors.core.ConnectorHandler;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.ToolProvider;
import ru.agimate.controlapi.connectors.core.ToolUsageMode;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.database.entities.ToolTariff;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.ToolTariffRepository;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Два поведения: сид перезаписывает строки, кроме MANUAL, и старт падает, если платный тул остался
 * без цены — иначе он молча списывал бы ноль.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ToolTariffBootstrap — сид тарифов и проверка платных тулов")
class ToolTariffBootstrapTest {

    private static final String CONNECTOR = "web";
    private static final String TOOL = "web_search";
    private static final BigDecimal SEEDED_POINTS = new BigDecimal("1");

    @Mock
    private ToolTariffRepository tariffRepository;

    @Mock
    private ConnectorRegistry connectorRegistry;

    @InjectMocks
    private ToolTariffBootstrap bootstrap;

    /** One bean that is both a handler and a tool provider, so the registry sees it as a tool source. */
    private interface ToolConnector extends ConnectorHandler, ToolProvider {
    }

    @Nested
    @DisplayName("проверка платных тулов")
    class Validation {

        @Test
        @DisplayName("BILLABLE-тул без строки валит старт с именем коннектора и тула")
        void billableToolWithoutTariffFailsStartup() {
            when(tariffRepository.findAll()).thenReturn(List.of());
            givenTool(ToolUsageMode.BILLABLE);

            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> bootstrap.bootstrap(List.of()));

            assertTrue(error.getMessage().contains(CONNECTOR), error.getMessage());
            assertTrue(error.getMessage().contains(TOOL), error.getMessage());
        }

        @Test
        @DisplayName("BILLABLE-тул, покрытый строкой в базе, старт не валит")
        void billableToolCoveredByDatabaseRowIsAccepted() {
            when(tariffRepository.findAll()).thenReturn(List.of(tariff(PriceOrigin.SEED, SEEDED_POINTS)));
            givenTool(ToolUsageMode.BILLABLE);

            bootstrap.bootstrap(List.of());

            assertTrue(captureSaved().isEmpty(), "готовая строка не требует записи");
        }

        @Test
        @DisplayName("FREE-тул без строки не требует тарифа")
        void freeToolWithoutTariffIsAllowed() {
            when(tariffRepository.findAll()).thenReturn(List.of());
            givenTool(ToolUsageMode.FREE);

            bootstrap.bootstrap(List.of());

            assertTrue(captureSaved().isEmpty());
        }

        @Test
        @DisplayName("LLM-тул без строки не требует тарифа")
        void llmToolWithoutTariffIsAllowed() {
            when(tariffRepository.findAll()).thenReturn(List.of());
            givenTool(ToolUsageMode.LLM);

            bootstrap.bootstrap(List.of());

            assertTrue(captureSaved().isEmpty());
        }
    }

    @Nested
    @DisplayName("сид тарифов")
    class Seeding {

        @Test
        @DisplayName("отсутствующая строка создаётся с происхождением SEED")
        void insertsMissingRow() {
            when(tariffRepository.findAll()).thenReturn(List.of());
            when(connectorRegistry.getHandlers()).thenReturn(List.of());

            bootstrap.bootstrap(List.of(entry(SEEDED_POINTS)));

            List<ToolTariff> saved = captureSaved();
            assertEquals(1, saved.size());
            ToolTariff row = saved.getFirst();
            assertEquals(CONNECTOR, row.getConnectorCode());
            assertEquals(TOOL, row.getToolName());
            assertEquals(0, SEEDED_POINTS.compareTo(row.getPointsPerCall()));
            assertEquals(PriceOrigin.SEED, row.getPriceOrigin());
        }

        @Test
        @DisplayName("строка с ценой SEED перезаписывается ценой сида")
        void refreshesSeededRow() {
            ToolTariff stale = tariff(PriceOrigin.SEED, new BigDecimal("5"));
            when(tariffRepository.findAll()).thenReturn(List.of(stale));
            when(connectorRegistry.getHandlers()).thenReturn(List.of());

            bootstrap.bootstrap(List.of(entry(SEEDED_POINTS)));

            assertEquals(0, SEEDED_POINTS.compareTo(stale.getPointsPerCall()));
            assertTrue(captureSaved().contains(stale));
        }

        @Test
        @DisplayName("ручная цена MANUAL не перезаписывается")
        void keepsManualPrice() {
            ToolTariff manual = tariff(PriceOrigin.MANUAL, new BigDecimal("42"));
            when(tariffRepository.findAll()).thenReturn(List.of(manual));
            when(connectorRegistry.getHandlers()).thenReturn(List.of());

            bootstrap.bootstrap(List.of(entry(SEEDED_POINTS)));

            assertEquals(0, new BigDecimal("42").compareTo(manual.getPointsPerCall()),
                    "ручная цена — не повод её перетирать сидом");
            assertEquals(PriceOrigin.MANUAL, manual.getPriceOrigin());
            assertTrue(captureSaved().isEmpty(), "MANUAL-строка не должна попадать в UPDATE");
        }

        @Test
        @DisplayName("строка вне сида не трогается")
        void leavesForeignRowAlone() {
            ToolTariff foreign = ToolTariff.builder()
                    .id(UUID.randomUUID())
                    .connectorCode("acme")
                    .toolName("private")
                    .pointsPerCall(new BigDecimal("7"))
                    .build();
            when(tariffRepository.findAll()).thenReturn(List.of(foreign));
            when(connectorRegistry.getHandlers()).thenReturn(List.of());

            bootstrap.bootstrap(List.of(entry(SEEDED_POINTS)));

            assertTrue(captureSaved().stream().noneMatch(row -> row == foreign));
            assertEquals(0, new BigDecimal("7").compareTo(foreign.getPointsPerCall()));
        }
    }

    @Nested
    @DisplayName("конкурентный холодный старт")
    class ColdStartRace {

        @Test
        @DisplayName("проигранная вставка повторяется и видит строку победителя")
        void retriesAfterConcurrentInsert() {
            ToolTariff winner = tariff(PriceOrigin.SEED, SEEDED_POINTS);
            when(tariffRepository.findAll()).thenReturn(List.of(), List.of(winner));
            when(tariffRepository.saveAll(anyList()))
                    .thenThrow(new DataIntegrityViolationException("uq_tool_tariffs_key"))
                    .thenReturn(List.of());
            when(connectorRegistry.getHandlers()).thenReturn(List.of());

            bootstrap.bootstrap(List.of(entry(SEEDED_POINTS)));

            verify(tariffRepository, times(2)).saveAll(anyList());
            assertEquals(PriceOrigin.SEED, winner.getPriceOrigin());
        }

        @Test
        @DisplayName("повтор не перетирает MANUAL-цену, вставленную конкурентной репликой")
        void retryKeepsConcurrentManualPrice() {
            ToolTariff manual = tariff(PriceOrigin.MANUAL, new BigDecimal("42"));
            when(tariffRepository.findAll()).thenReturn(List.of(), List.of(manual));
            when(tariffRepository.saveAll(anyList()))
                    .thenThrow(new DataIntegrityViolationException("uq_tool_tariffs_key"))
                    .thenReturn(List.of());
            when(connectorRegistry.getHandlers()).thenReturn(List.of());

            bootstrap.bootstrap(List.of(entry(SEEDED_POINTS)));

            assertEquals(0, new BigDecimal("42").compareTo(manual.getPointsPerCall()),
                    "ручная цена — не повод её перетирать сидом");
            assertEquals(PriceOrigin.MANUAL, manual.getPriceOrigin());
            verify(tariffRepository, times(2)).saveAll(anyList());
        }
    }

    private void givenTool(ToolUsageMode mode) {
        ToolConnector handler = org.mockito.Mockito.mock(ToolConnector.class);
        Map<String, ConnectorToolSpec> tools = Collections.singletonMap(TOOL, null);
        when(handler.connectorCode()).thenReturn(CONNECTOR);
        when(handler.getTools()).thenReturn(tools);
        when(handler.usageMode(TOOL)).thenReturn(mode);
        when(connectorRegistry.getHandlers()).thenReturn(List.of(handler));
    }

    private static ToolTariff tariff(PriceOrigin origin, BigDecimal points) {
        return ToolTariff.builder()
                .id(UUID.randomUUID())
                .connectorCode(CONNECTOR)
                .toolName(TOOL)
                .pointsPerCall(points)
                .priceOrigin(origin)
                .build();
    }

    private static ToolTariffSeedEntry entry(BigDecimal points) {
        return new ToolTariffSeedEntry(CONNECTOR, TOOL, points);
    }

    @SuppressWarnings("unchecked")
    private List<ToolTariff> captureSaved() {
        ArgumentCaptor<List<ToolTariff>> saved = ArgumentCaptor.forClass(List.class);
        verify(tariffRepository).saveAll(saved.capture());
        return saved.getValue();
    }
}
