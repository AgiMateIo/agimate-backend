package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The plan the overview was built for")
public record PlanRefResponse(
        @Schema(description = "Stable identifier")
        String code,

        @Schema(description = "Human-readable name")
        String name,

        @Schema(description = "ASSIGNED for an explicit assignment, FREE for the system fallback")
        String source
) {
}
