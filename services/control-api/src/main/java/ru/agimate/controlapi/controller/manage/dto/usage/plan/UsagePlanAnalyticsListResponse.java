package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "Per-plan usage and spend over a period")
public record UsagePlanAnalyticsListResponse(
        @Schema(description = "Start of the period")
        LocalDateTime from,

        @Schema(description = "End of the period")
        LocalDateTime to,

        @Schema(description = "Plans in the code order of the plans listing")
        List<UsagePlanAnalyticsResponse> plans
) {
}
