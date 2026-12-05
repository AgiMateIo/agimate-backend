package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

@Schema(description = "Points one call of a connector tool costs")
public record UpdateToolTariffRequest(
        @NotNull
        @DecimalMin("0")
        @Digits(integer = 14, fraction = 6)
        @Schema(description = "Points per call; 0 keeps the row and makes the call free")
        BigDecimal pointsPerCall
) {
}
