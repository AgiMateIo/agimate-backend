package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * A plan is created as a whole set: both window limits and the caps of its slices. An empty cap
 * list is legal and means the plan-wide limit only.
 */
@Schema(description = "Create a plan with both window limits and its caps")
public record CreateUsagePlanRequest(
        @NotBlank
        @Schema(description = "Stable identifier (free, start, pro); immutable once created")
        String code,

        @NotBlank
        @Schema(description = "Human-readable name")
        String name,

        @NotNull
        @Valid
        @Schema(description = "The two window limits")
        PlanLimitsRequest limits,

        @NotNull
        @Schema(description = "Caps of the slices; an empty list is legal")
        List<@NotNull @Valid PlanCapRequest> caps,

        @Schema(description = "Days without an authorized call before jobs and triggers are "
                + "suspended; null disables")
        Integer inactivityDays
) {
}
