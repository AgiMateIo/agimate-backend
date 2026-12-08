package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;

import java.math.BigDecimal;

@Schema(description = "The two window limits of a plan")
public record PlanLimitsResponse(
        @Schema(description = "Points per five-hour window")
        BigDecimal fiveHours,

        @Schema(description = "Points per weekly window")
        BigDecimal week
) {
    public static PlanLimitsResponse from(PlanLimits limits) {
        return new PlanLimitsResponse(limits.fiveHours(), limits.week());
    }
}
