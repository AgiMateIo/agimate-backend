package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;

import java.math.BigDecimal;

/**
 * Replaces the row's hand-entered prices entirely. A null field leaves that class unpriced: the
 * effective value then falls through to the curated defaults or the configured rates. To make a
 * class free, send zero — null means «inherit», not «free». Use the reset endpoint to return the row
 * to the provider's own prices.
 */
@Schema(description = "Hand-entered prices of a model; null — inherit, 0 — free")
public record UpdateModelPriceRequest(
        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Points per million input tokens")
        BigDecimal inputPointsPerMtok,

        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Points per million output tokens")
        BigDecimal outputPointsPerMtok,

        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Points per million cache-read tokens")
        BigDecimal cacheReadPointsPerMtok,

        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Points per million cache-write tokens")
        BigDecimal cacheWritePointsPerMtok,

        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Flat points per call")
        BigDecimal callPoints
) {
}
