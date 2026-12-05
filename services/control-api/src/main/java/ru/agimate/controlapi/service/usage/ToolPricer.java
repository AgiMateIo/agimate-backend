package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.repositories.ToolTariffRepository;

/** A tool with a tariff row is estimated at that price; a tool without one is free. */
@Component
@RequiredArgsConstructor
public class ToolPricer {

    private final ToolTariffRepository tariffRepository;

    public ToolPrice toolPrice(String connectorCode, String toolName) {
        return tariffRepository.findByConnectorCodeAndToolName(connectorCode, toolName)
                .map(tariff -> new ToolPrice(Points.of(tariff.getPointsPerCall()), PricingMode.ESTIMATE))
                .orElse(new ToolPrice(Points.ZERO, PricingMode.FREE));
    }
}
