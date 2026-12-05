package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.connectors.core.ConnectorHandler;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.ToolProvider;
import ru.agimate.controlapi.connectors.core.ToolUsageMode;
import ru.agimate.controlapi.controller.manage.dto.usage.ToolTariffResponse;
import ru.agimate.controlapi.database.entities.ToolTariff;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.ToolTariffRepository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The admin price sheet for connector tools: what the registry declares, what a tariff row prices,
 * and the hand-entered override. Billing follows the declared {@link ToolUsageMode}, so only a
 * {@code BILLABLE} tool can be priced — a tariff on any other tool would never be charged.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ToolTariffService {

    private final ConnectorRegistry connectorRegistry;
    private final ToolTariffRepository tariffRepository;

    public List<ToolTariffResponse> list(String connectorCode) {
        Map<ToolKey, ToolTariff> rows = tariffRepository.findAll().stream()
                .collect(Collectors.toMap(t -> new ToolKey(t.getConnectorCode(), t.getToolName()),
                        Function.identity(), (a, b) -> a));
        List<ToolTariffResponse> result = new ArrayList<>();
        Set<ToolKey> registered = new HashSet<>();
        for (ConnectorHandler handler : connectorRegistry.getHandlers()) {
            if (connectorCode != null && !connectorCode.equals(handler.connectorCode())) {
                continue;
            }
            if (!(handler instanceof ToolProvider provider)) {
                continue;
            }
            for (String toolName : provider.getTools().keySet()) {
                ToolKey key = new ToolKey(handler.connectorCode(), toolName);
                registered.add(key);
                result.add(response(key, provider.usageMode(toolName), rows.get(key)));
            }
        }
        // A row whose tool is gone — a connector removed from the build — is still an admin's business.
        rows.forEach((key, row) -> {
            if (!registered.contains(key)
                    && (connectorCode == null || connectorCode.equals(key.connectorCode()))) {
                result.add(response(key, null, row));
            }
        });
        result.sort(Comparator.comparing(ToolTariffResponse::connectorCode)
                .thenComparing(ToolTariffResponse::toolName));
        return result;
    }

    /** An upsert: the row is created for the first price and rewritten afterwards. */
    @Transactional
    public ToolTariffResponse upsert(String connectorCode, String toolName, BigDecimal pointsPerCall) {
        ToolUsageMode mode = requireRegistered(connectorCode, toolName);
        if (mode != ToolUsageMode.BILLABLE) {
            throw new BadRequestStatusException("Only a billable tool can be priced: "
                    + connectorCode + "." + toolName + " is " + mode);
        }
        ToolTariff row = tariffRepository.findByConnectorCodeAndToolName(connectorCode, toolName)
                .orElseGet(() -> ToolTariff.builder()
                        .connectorCode(connectorCode)
                        .toolName(toolName)
                        .build());
        row.setPointsPerCall(pointsPerCall);
        row.setPriceOrigin(PriceOrigin.MANUAL);
        return response(new ToolKey(connectorCode, toolName), mode, tariffRepository.save(row));
    }

    /**
     * A billable tool cannot lose its row: {@link ToolTariffBootstrap} treats a missing tariff as a
     * startup failure, and until then the tool would silently be free. Zero is the way to make it free.
     */
    @Transactional
    public void delete(String connectorCode, String toolName) {
        if (registeredMode(connectorCode, toolName) == ToolUsageMode.BILLABLE) {
            throw new ConflictStatusException("A billable tool must keep its tariff row; "
                    + "set the price to 0 to make the call free");
        }
        ToolTariff row = tariffRepository.findByConnectorCodeAndToolName(connectorCode, toolName)
                .orElseThrow(() -> new NotFoundStatusException(
                        "Tool tariff not found: " + connectorCode + "." + toolName));
        tariffRepository.delete(row);
    }

    private ToolUsageMode requireRegistered(String connectorCode, String toolName) {
        ConnectorHandler handler = connectorRegistry.findHandler(connectorCode)
                .orElseThrow(() -> new NotFoundStatusException("Connector not found: " + connectorCode));
        ToolProvider provider = handler instanceof ToolProvider candidate ? candidate : null;
        if (provider == null || !provider.getTools().containsKey(toolName)) {
            throw new NotFoundStatusException("Tool not found: " + connectorCode + "." + toolName);
        }
        return provider.usageMode(toolName);
    }

    private ToolUsageMode registeredMode(String connectorCode, String toolName) {
        return connectorRegistry.findHandler(connectorCode)
                .filter(ToolProvider.class::isInstance)
                .map(ToolProvider.class::cast)
                .filter(provider -> provider.getTools().containsKey(toolName))
                .map(provider -> provider.usageMode(toolName))
                .orElse(null);
    }

    private static ToolTariffResponse response(ToolKey key, ToolUsageMode mode, ToolTariff row) {
        return new ToolTariffResponse(key.connectorCode(), key.toolName(), mode,
                row == null ? null : row.getPointsPerCall(),
                row == null ? null : row.getPriceOrigin());
    }

    private record ToolKey(String connectorCode, String toolName) {
    }
}
