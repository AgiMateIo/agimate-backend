package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;

import java.math.BigDecimal;

/**
 * The two window limits of a plan. Two explicit fields instead of a map: the validation annotations
 * and the OpenAPI schema stay readable.
 */
@Schema(description = "The two window limits of a plan")
public record PlanLimitsRequest(
        @NotNull
        @DecimalMin("0.000001")
        @Schema(description = "Points per five-hour window")
        BigDecimal fiveHours,

        @NotNull
        @DecimalMin("0.000001")
        @Schema(description = "Points per weekly window")
        BigDecimal week
) {
    public PlanLimits toPlanLimits() {
        return new PlanLimits(fiveHours, week);
    }
}
