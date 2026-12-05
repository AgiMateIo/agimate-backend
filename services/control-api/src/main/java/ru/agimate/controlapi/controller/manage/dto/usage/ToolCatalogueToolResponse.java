package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.enums.PriceOrigin;

import java.math.BigDecimal;

@Schema(description = "One tool of a connector and the points its call costs")
public record ToolCatalogueToolResponse(
        @Schema(description = "Tool name — the second half of a price key")
        String toolName,

        @Schema(description = "Human-readable title, when the tool declares one")
        String title,

        @Schema(description = "What the tool does")
        String description,

        @Schema(description = "Points per call; null — no price row, the call is free")
        BigDecimal pointsPerCall,

        @Schema(description = "MANUAL — set by an admin, SEED — from the shipped price file; "
                + "null — no price row")
        PriceOrigin priceOrigin
) {
}
