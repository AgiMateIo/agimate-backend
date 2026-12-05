package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.connectors.core.ConnectorEnv;
import ru.agimate.controlapi.connectors.core.ConnectorHandler;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.ToolProvider;
import ru.agimate.controlapi.connectors.core.ToolUsageMode;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.controller.manage.dto.usage.ToolTariffResponse;
import ru.agimate.controlapi.database.entities.ToolTariff;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.ToolTariffRepository;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("ToolTariffService: тарифы тулов для админки")
class ToolTariffServiceTest {

    private final ToolTariffRepository tariffRepository = mock(ToolTariffRepository.class);
    private final ToolTariffService service = new ToolTariffService(
            new ConnectorRegistry(List.<ConnectorHandler>of(
                    new TestConnector("web", Map.of(
                            "web_search", ToolUsageMode.BILLABLE,
                            "web_read", ToolUsageMode.FREE)),
                    new TestConnector("media", Map.of(
                            "media_generate", ToolUsageMode.LLM)))),
            tariffRepository);

    @Test
    @DisplayName("список объединяет реестр и тарифы, осиротевшая строка остаётся без режима")
    void listUnionsRegistryAndTariffs() {
        when(tariffRepository.findAll()).thenReturn(List.of(
                tariff("web", "web_search", "1", PriceOrigin.SEED),
                tariff("gone", "old_tool", "2", PriceOrigin.MANUAL)));

        List<ToolTariffResponse> result = service.list(null);

        assertEquals(List.of(
                new ToolTariffResponse("gone", "old_tool", null, new BigDecimal("2"), PriceOrigin.MANUAL),
                new ToolTariffResponse("media", "media_generate", ToolUsageMode.LLM, null, null),
                new ToolTariffResponse("web", "web_read", ToolUsageMode.FREE, null, null),
                new ToolTariffResponse("web", "web_search", ToolUsageMode.BILLABLE,
                        new BigDecimal("1"), PriceOrigin.SEED)),
                result);
    }

    @Test
    @DisplayName("фильтр по коннектору оставляет только его тулы")
    void listFiltersByConnector() {
        when(tariffRepository.findAll()).thenReturn(List.of(
                tariff("gone", "old_tool", "2", PriceOrigin.MANUAL)));

        List<ToolTariffResponse> result = service.list("web");

        assertEquals(2, result.size());
        assertEquals("web", result.get(0).connectorCode());
    }

    @Test
    @DisplayName("новая цена создаёт ручную строку тарифа")
    void upsertCreatesManualRow() {
        when(tariffRepository.findByConnectorCodeAndToolName("web", "web_search"))
                .thenReturn(Optional.empty());
        when(tariffRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ToolTariffResponse response = service.upsert("web", "web_search", new BigDecimal("3"));

        assertEquals(new BigDecimal("3"), response.pointsPerCall());
        assertEquals(PriceOrigin.MANUAL, response.priceOrigin());
        assertEquals(ToolUsageMode.BILLABLE, response.usageMode());
        verify(tariffRepository).save(any(ToolTariff.class));
    }

    @Test
    @DisplayName("цену нельзя поставить тулу, который платформа не списывает")
    void upsertRejectsNonBillableTool() {
        assertThrows(BadRequestStatusException.class,
                () -> service.upsert("web", "web_read", new BigDecimal("3")));
        assertThrows(BadRequestStatusException.class,
                () -> service.upsert("media", "media_generate", new BigDecimal("3")));
        verify(tariffRepository, never()).save(any());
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
    @DisplayName("у billable-тула строку удалить нельзя: бесплатность — это цена 0")
    void deleteRejectsBillableTool() {
        assertThrows(ConflictStatusException.class, () -> service.delete("web", "web_search"));
        verify(tariffRepository, never()).delete(any());
    }

    @Test
    @DisplayName("строка осиротевшего тула удаляется")
    void deleteRemovesOrphanRow() {
        ToolTariff orphan = tariff("gone", "old_tool", "2", PriceOrigin.MANUAL);
        when(tariffRepository.findByConnectorCodeAndToolName("gone", "old_tool"))
                .thenReturn(Optional.of(orphan));

        service.delete("gone", "old_tool");

        verify(tariffRepository).delete(orphan);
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

    /** Registry stub: the tariff admin only reads tool names and their usage modes. */
    private static final class TestConnector implements ConnectorHandler, ToolProvider {

        private final String code;
        private final Map<String, ToolUsageMode> modes;

        private TestConnector(String code, Map<String, ToolUsageMode> modes) {
            this.code = code;
            this.modes = modes;
        }

        @Override
        public String connectorCode() {
            return code;
        }

        @Override
        public Map<String, ConnectorToolSpec> getTools() {
            Map<String, ConnectorToolSpec> tools = new HashMap<>();
            modes.keySet().forEach(name -> tools.put(name, null));
            return tools;
        }

        @Override
        public Map<String, Object> executeTool(ConnectorEnv env, String toolName,
                                               Map<String, Object> args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ToolUsageMode usageMode(String toolName) {
            return modes.get(toolName);
        }
    }
}
