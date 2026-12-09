package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "How close the users of one plan are to its window limits over a period")
public record UsagePlanPressureResponse(
        @Schema(description = "Plan id")
        UUID planId,

        @Schema(description = "Plan code")
        String code,

        @Schema(description = "Plan name")
        String name,

        @Schema(description = "Start of the period in UTC")
        LocalDateTime from,

        @Schema(description = "End of the period in UTC, exclusive")
        LocalDateTime to,

        @Schema(description = "Pressure on the five-hour limit")
        UsageWindowPressureResponse fiveHours,

        @Schema(description = "Pressure on the weekly limit")
        UsageWindowPressureResponse week,

        @Schema(description = "Per-user peaks, highest five-hour peak first")
        List<UsagePlanPressureUserResponse> users
) {
}
