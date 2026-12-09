package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Schema(description = "Usage and spend of one plan over a period")
public record UsagePlanAnalyticsResponse(
        @Schema(description = "Plan id")
        UUID planId,

        @Schema(description = "Plan code; users without an assignment are counted under free")
        String code,

        @Schema(description = "Plan name")
        String name,

        @Schema(description = "Users assigned to the plan")
        long assignedUsers,

        @Schema(description = "Users with platform spend in the period")
        long activeUsers,

        @Schema(description = "Platform points spent in the period")
        BigDecimal points,

        @Schema(description = "Platform calls in the period")
        long calls,

        @Schema(description = "Points spent from users' own model keys")
        BigDecimal byokPoints,

        @Schema(description = "Calls paid from users' own model keys")
        long byokCalls,

        @Schema(description = "Distribution of platform points per active user")
        PointsDistributionResponse perUser,

        @Schema(description = "Platform LLM spend by model purpose, largest first")
        List<UsagePurposeSpendResponse> purposes,

        @Schema(description = "Platform tool spend by connector and tool, largest first")
        List<UsageToolSpendResponse> tools
) {
}
