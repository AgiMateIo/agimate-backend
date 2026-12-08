package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "A user's plan and its spend over both sliding windows")
public record UsagePlanOverviewResponse(
        @Schema(description = "The plan behind the limits")
        PlanRefResponse plan,

        @Schema(description = "Both windows in the order FIVE_HOURS, WEEK")
        List<UsageWindowResponse> windows
) {
}
