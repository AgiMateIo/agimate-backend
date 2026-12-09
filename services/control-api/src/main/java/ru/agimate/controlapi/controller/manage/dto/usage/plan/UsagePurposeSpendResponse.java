package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.enums.LlmPurpose;

import java.math.BigDecimal;

@Schema(description = "Platform LLM spend of one model purpose")
public record UsagePurposeSpendResponse(
        @Schema(description = "Model purpose; null for an unknown or absent purpose in historical rows")
        LlmPurpose purpose,

        @Schema(description = "Points spent")
        BigDecimal points,

        @Schema(description = "Number of calls")
        long calls
) {
}
