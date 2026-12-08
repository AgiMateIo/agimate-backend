package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

@Schema(description = "Spend of one connector tool over a window")
public record UsageToolResponse(
        @Schema(description = "Connector of the tool")
        String connectorCode,

        @Schema(description = "Tool name")
        String toolName,

        @Schema(description = "Points spent")
        BigDecimal points,

        @Schema(description = "points as a percentage of the window limit")
        BigDecimal percentOfLimit,

        @Schema(description = "points as a percentage of the window spend")
        BigDecimal percentOfSpend,

        @Schema(description = "Number of calls")
        long calls,

        @Schema(description = "Cap of the tool in the window; null when it has no cap")
        BigDecimal capPoints,

        @Schema(description = "points as a percentage of the cap; null when it has no cap")
        BigDecimal percentOfCap
) {
}
