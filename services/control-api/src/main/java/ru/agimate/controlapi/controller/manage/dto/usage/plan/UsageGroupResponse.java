package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.math.BigDecimal;

@Schema(description = "A cap on a whole resource and the spend it covers")
public record UsageGroupResponse(
        @Schema(description = "Resource the cap applies to")
        UsageResource resource,

        @Schema(description = "Points spent under the cap")
        BigDecimal points,

        @Schema(description = "Cap of the window in points")
        BigDecimal capPoints,

        @Schema(description = "points as a percentage of the window limit")
        BigDecimal percentOfLimit,

        @Schema(description = "points as a percentage of the cap")
        BigDecimal percentOfCap
) {
}
