package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.projections.PlanUserPeakRow;

import java.math.BigDecimal;
import java.util.UUID;

@Schema(description = "One user's peaks and spend under a plan")
public record UsagePlanPressureUserResponse(
        @Schema(description = "User id")
        UUID userId,

        @Schema(description = "Highest sliding five-hour platform spend in the period")
        BigDecimal peak5h,

        @Schema(description = "Highest sliding weekly platform spend in the period")
        BigDecimal peakWeek,

        @Schema(description = "Platform points spent in the period")
        BigDecimal points,

        @Schema(description = "Platform calls in the period")
        long calls
) {
    public static UsagePlanPressureUserResponse from(PlanUserPeakRow row) {
        return new UsagePlanPressureUserResponse(row.userId(), row.peak5h(), row.peakWeek(),
                row.points(), row.calls());
    }
}
