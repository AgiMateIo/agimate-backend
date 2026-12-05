package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.enums.PriceOrigin;

import java.math.BigDecimal;

@Schema(description = "A connector tool and the points one call of it costs")
public record ToolPointsResponse(
        @Schema(description = "Connector code")
        String connectorCode,

        @Schema(description = "Tool name")
        String toolName,

        @Schema(description = "Points per call; a column of the price table, no fallback")
        BigDecimal pointsPerCall,

        @Schema(description = "MANUAL — set by an admin, SEED — from the shipped price file")
        PriceOrigin priceOrigin
) {
}
