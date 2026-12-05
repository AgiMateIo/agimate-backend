package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.connectors.core.ConnectorEnv;
import ru.agimate.controlapi.connectors.core.ConnectorHandler;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.ToolProvider;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.controller.manage.dto.usage.ToolCatalogueResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.ToolPointsResponse;
import ru.agimate.controlapi.database.entities.ToolTariff;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.ToolTariffRepository;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("ToolTariffService: цены инструментов для админки")
class ToolTariffServiceTest {

    private final ToolTariffRepository tariffRepository = mock(ToolTariffRepository.class);
    private final ToolTariffService service = new ToolTariffService(
            new ConnectorRegistry(List.<ConnectorHandler>of(
                    new TestConnector("web", Set.of("web_search", "web_read")),
                    new TestConnector("media", Set.of("gen_image")))),
            tariffRepository);

    @Test
    @DisplayName("каталог: коннекторы с их тулами и текущей ценой, отсортированные")
    void catalogueJoinsToolsAndPrices() {
        when(tariffRepository.findAll()).thenReturn(List.of(
                tariff("web", "web_search", "1", PriceOrigin.SEED)));

        List<ToolCatalogueResponse> result = service.catalogue();

        assertEquals(List.of("media", "web"),
                result.stream().map(ToolCatalogueResponse::connectorCode).toList());
        ToolCatalogueResponse web = result.get(1);
        assertEquals(List.of("web_read", "web_search"),
                web.tools().stream().map(tool -> tool.toolName()).toList());
        assertEquals(new BigDecimal("1"), web.tools().get(1).pointsPerCall());
        assertEquals(PriceOrigin.SEED, web.tools().get(1).priceOrigin());
        assertNull(web.tools().get(0).pointsPerCall(), "без строки цены тул бесплатен");
    }

    @Test
    @DisplayName("список — строки таблицы, отсортированные по коннектору и тулу")
    void listReadsTheTableOnly() {
        when(tariffRepository.findAll()).thenReturn(List.of(
                tariff("web", "web_search", "1", PriceOrigin.SEED),
                tariff("gone", "old_tool", "2", PriceOrigin.MANUAL)));

        List<ToolPointsResponse> result = service.list(null);

        assertEquals(List.of(
                new ToolPointsResponse("gone", "old_tool", new BigDecimal("2"), PriceOrigin.MANUAL),
                new ToolPointsResponse("web", "web_search", new BigDecimal("1"), PriceOrigin.SEED)),
                result);
    }

    @Test
    @DisplayName("фильтр по коннектору оставляет только его строки")
    void listFiltersByConnector() {
        when(tariffRepository.findAll()).thenReturn(List.of(
                tariff("web", "web_search", "1", PriceOrigin.SEED),
                tariff("gone", "old_tool", "2", PriceOrigin.MANUAL)));

        List<ToolPointsResponse> result = service.list("web");

        assertEquals(1, result.size());
        assertEquals("web_search", result.getFirst().toolName());
    }

    @Test
    @DisplayName("новая цена создаёт ручную строку")
    void upsertCreatesManualRow() {
        when(tariffRepository.findByConnectorCodeAndToolName("web", "web_search"))
                .thenReturn(Optional.empty());
        when(tariffRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ToolPointsResponse response = service.upsert("web", "web_search", new BigDecimal("3"));

        assertEquals(new BigDecimal("3"), response.pointsPerCall());
        assertEquals(PriceOrigin.MANUAL, response.priceOrigin());
        verify(tariffRepository).save(any(ToolTariff.class));
    }

    @Test
    @DisplayName("неизвестный тул или коннектор — 404")
    void upsertRejectsUnknownTool() {
        assertThrows(NotFoundStatusException.class,
                () -> service.upsert("web", "no_such_tool", new BigDecimal("3")));
        assertThrows(NotFoundStatusException.class,
                () -> service.upsert("no_such_connector", "web_search", new BigDecimal("3")));
    }

    @Test
    @DisplayName("удаление строки делает тул бесплатным")
    void deleteRemovesRow() {
        ToolTariff row = tariff("web", "web_search", "2", PriceOrigin.MANUAL);
        when(tariffRepository.findByConnectorCodeAndToolName("web", "web_search"))
                .thenReturn(Optional.of(row));

        service.delete("web", "web_search");

        verify(tariffRepository).delete(row);
    }

    @Test
    @DisplayName("удаление отсутствующей строки — 404")
    void deleteMissingRowIsNotFound() {
        when(tariffRepository.findByConnectorCodeAndToolName("web", "web_read"))
                .thenReturn(Optional.empty());

        assertThrows(NotFoundStatusException.class, () -> service.delete("web", "web_read"));
    }

    private static ToolTariff tariff(String connectorCode, String toolName, String points,
                                     PriceOrigin origin) {
        return ToolTariff.builder()
                .connectorCode(connectorCode)
                .toolName(toolName)
                .pointsPerCall(new BigDecimal(points))
                .priceOrigin(origin)
                .build();
    }

    /** Registry stub: the price list only needs each connector's tool names. */
    private static final class TestConnector implements ConnectorHandler, ToolProvider {

        private final String code;
        private final Set<String> toolNames;

        private TestConnector(String code, Set<String> toolNames) {
            this.code = code;
            this.toolNames = toolNames;
        }

        @Override
        public String connectorCode() {
            return code;
        }

        @Override
        public Map<String, ConnectorToolSpec> getTools() {
            Map<String, ConnectorToolSpec> tools = new HashMap<>();
            toolNames.forEach(name -> tools.put(name, null));
            return tools;
        }

        @Override
        public Map<String, Object> executeTool(ConnectorEnv env, String toolName,
                                               Map<String, Object> args) {
            throw new UnsupportedOperationException();
        }
    }
}
