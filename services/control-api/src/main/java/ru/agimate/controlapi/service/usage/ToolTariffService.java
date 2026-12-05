package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.connectors.core.ConnectorHandler;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.ToolProvider;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.controller.manage.dto.usage.ToolCatalogueResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.ToolCatalogueToolResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.ToolPointsResponse;
import ru.agimate.controlapi.database.entities.ToolTariff;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.ToolTariffRepository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The admin price list of connector tools: the rows of {@code tool_tariffs}, nothing else. The table
 * is the single source of billing — a tool with a row is charged at that price, a tool without one is
 * free — so a new price is an insert and «free» is either a missing row or a zero price.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ToolTariffService {

    private final ConnectorRegistry connectorRegistry;
    private final ToolTariffRepository tariffRepository;

    /**
     * The picker's view: every registered tool with the price it currently carries. A connector with
     * no static tools (a dynamic one) is left out — there is nothing to price by name.
     */
    public List<ToolCatalogueResponse> catalogue() {
        Map<ToolKey, ToolTariff> prices = tariffRepository.findAll().stream()
                .collect(Collectors.toMap(
                        row -> new ToolKey(row.getConnectorCode(), row.getToolName()),
                        Function.identity(), (a, b) -> a));
        List<ToolCatalogueResponse> result = new ArrayList<>();
        for (ConnectorHandler handler : connectorRegistry.getHandlers()) {
            if (!(handler instanceof ToolProvider provider)) {
                continue;
            }
            List<ToolCatalogueToolResponse> tools = provider.getTools().entrySet().stream()
                    .map(tool -> toolRow(handler.connectorCode(), tool.getKey(), tool.getValue(),
                            prices.get(new ToolKey(handler.connectorCode(), tool.getKey()))))
                    .sorted(Comparator.comparing(ToolCatalogueToolResponse::toolName))
                    .toList();
            if (tools.isEmpty()) {
                continue;
            }
            result.add(new ToolCatalogueResponse(handler.connectorCode(), handler.connectorName(),
                    handler.connectorDescription(), tools));
        }
        result.sort(Comparator.comparing(ToolCatalogueResponse::connectorCode));
        return result;
    }

    public List<ToolPointsResponse> list(String connectorCode) {
        return tariffRepository.findAll().stream()
                .filter(row -> connectorCode == null || connectorCode.equals(row.getConnectorCode()))
                .map(ToolTariffService::response)
                .sorted(Comparator.comparing(ToolPointsResponse::connectorCode)
                        .thenComparing(ToolPointsResponse::toolName))
                .toList();
    }

    /** An upsert: the row is created for the first price and rewritten afterwards. */
    @Transactional
    public ToolPointsResponse upsert(String connectorCode, String toolName, BigDecimal pointsPerCall) {
        requireRegistered(connectorCode, toolName);
        ToolTariff row = tariffRepository.findByConnectorCodeAndToolName(connectorCode, toolName)
                .orElseGet(() -> ToolTariff.builder()
                        .connectorCode(connectorCode)
                        .toolName(toolName)
                        .build());
        row.setPointsPerCall(pointsPerCall);
        row.setPriceOrigin(PriceOrigin.MANUAL);
        return response(tariffRepository.save(row));
    }

    /** Removing the row makes the tool free: billing follows the table. */
    @Transactional
    public void delete(String connectorCode, String toolName) {
        ToolTariff row = tariffRepository.findByConnectorCodeAndToolName(connectorCode, toolName)
                .orElseThrow(() -> new NotFoundStatusException(
                        "Tool price not found: " + connectorCode + "." + toolName));
        tariffRepository.delete(row);
    }

    /** A price for a tool the build does not register would never be charged — a typo, not a feature. */
    private void requireRegistered(String connectorCode, String toolName) {
        ConnectorHandler handler = connectorRegistry.findHandler(connectorCode)
                .orElseThrow(() -> new NotFoundStatusException("Connector not found: " + connectorCode));
        if (!(handler instanceof ToolProvider provider) || !provider.getTools().containsKey(toolName)) {
            throw new NotFoundStatusException("Tool not found: " + connectorCode + "." + toolName);
        }
    }

    private static ToolCatalogueToolResponse toolRow(String connectorCode, String toolName,
                                                     ConnectorToolSpec spec, ToolTariff price) {
        return new ToolCatalogueToolResponse(toolName,
                spec == null ? null : spec.title(),
                spec == null ? null : spec.description(),
                price == null ? null : price.getPointsPerCall(),
                price == null ? null : price.getPriceOrigin());
    }

    private static ToolPointsResponse response(ToolTariff row) {
        return new ToolPointsResponse(row.getConnectorCode(), row.getToolName(),
                row.getPointsPerCall(), row.getPriceOrigin());
    }

    private record ToolKey(String connectorCode, String toolName) {
    }
}
