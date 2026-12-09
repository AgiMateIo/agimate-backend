package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.service.usage.plan.Percentiles;

import java.math.BigDecimal;

@Schema(description = "Distribution of points spent per user")
public record PointsDistributionResponse(
        @Schema(description = "Users in the sample")
        long users,

        @Schema(description = "Mean points per user, scale 6")
        BigDecimal mean,

        @Schema(description = "50th percentile of points per user")
        BigDecimal p50,

        @Schema(description = "90th percentile of points per user")
        BigDecimal p90,

        @Schema(description = "99th percentile of points per user")
        BigDecimal p99,

        @Schema(description = "Maximum points per user")
        BigDecimal max
) {
    public static PointsDistributionResponse from(Percentiles distribution) {
        return new PointsDistributionResponse(
                distribution.users(),
                distribution.mean(),
                distribution.p50(),
                distribution.p90(),
                distribution.p99(),
                distribution.max());
    }
}
