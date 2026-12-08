package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.enums.LlmPurpose;

import java.math.BigDecimal;

@Schema(description = "Spend of one model purpose over a window")
public record UsagePurposeResponse(
        @Schema(description = "Model purpose; null for rows without a stored purpose")
        LlmPurpose purpose,

        @Schema(description = "Points spent")
        BigDecimal points,

        @Schema(description = "points as a percentage of the window limit")
        BigDecimal percentOfLimit,

        @Schema(description = "points as a percentage of the window spend")
        BigDecimal percentOfSpend,

        @Schema(description = "Number of calls")
        long calls,

        @Schema(description = "Cap of the purpose in the window; null when it has no cap")
        BigDecimal capPoints,

        @Schema(description = "points as a percentage of the cap; null when it has no cap")
        BigDecimal percentOfCap
) {
}
