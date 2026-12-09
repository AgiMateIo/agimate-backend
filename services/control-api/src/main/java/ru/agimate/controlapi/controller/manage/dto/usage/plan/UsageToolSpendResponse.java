package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

@Schema(description = "Platform tool spend of one connector tool")
public record UsageToolSpendResponse(
        @Schema(description = "Connector of the tool")
        String connectorCode,

        @Schema(description = "Tool name")
        String toolName,

        @Schema(description = "Points spent")
        BigDecimal points,

        @Schema(description = "Number of calls")
        long calls
) {
}
