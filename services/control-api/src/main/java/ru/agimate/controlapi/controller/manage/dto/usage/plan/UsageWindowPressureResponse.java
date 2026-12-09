package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.math.BigDecimal;

@Schema(description = "How close the users of a plan are to one window limit")
public record UsageWindowPressureResponse(
        @Schema(description = "Window")
        UsageWindowKind window,

        @Schema(description = "Limit of the window in points")
        BigDecimal limit,

        @Schema(description = "Users whose peak in the window reaches the limit")
        long exhaustedUsers,

        @Schema(description = "exhaustedUsers as a percentage of all users, scale 2")
        BigDecimal exhaustedShare,

        @Schema(description = "Distribution of the user peaks across the window")
        PointsDistributionResponse peaks
) {
}
