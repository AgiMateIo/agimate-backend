package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.connectors.core.ToolUsageMode;
import ru.agimate.controlapi.database.enums.PriceOrigin;

import java.math.BigDecimal;

@Schema(description = "A connector tool and its price per call")
public record ToolTariffResponse(
        @Schema(description = "Connector code")
        String connectorCode,

        @Schema(description = "Tool name")
        String toolName,

        @Schema(description = "LLM — charged through the model path, BILLABLE — priced per call here, "
                + "FREE — never charged; null — the tool is no longer registered and the row is a leftover")
        ToolUsageMode usageMode,

        @Schema(description = "Points per call; null — no tariff row, the tool is billed at zero")
        BigDecimal pointsPerCall,

        @Schema(description = "MANUAL — set by an admin, SEED — from the shipped tariff file; "
                + "null — no tariff row")
        PriceOrigin priceOrigin
) {
}
