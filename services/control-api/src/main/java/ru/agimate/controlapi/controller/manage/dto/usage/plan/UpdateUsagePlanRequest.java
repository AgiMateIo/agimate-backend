package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * A plan is edited as a whole set, so the missing caps are deleted. The code and the {@code system}
 * flag are not part of the body: neither changes after creation.
 */
@Schema(description = "Update a plan's name, both window limits and its caps")
public record UpdateUsagePlanRequest(
        @NotBlank
        @Schema(description = "Human-readable name")
        String name,

        @NotNull
        @Valid
        @Schema(description = "The two window limits")
        PlanLimitsRequest limits,

        @NotNull
        @Schema(description = "Caps of the slices; an empty list deletes every cap")
        List<@NotNull @Valid PlanCapRequest> caps,

        @Schema(description = "Days without an authorized call before jobs and triggers are "
                + "suspended; null disables")
        Integer inactivityDays,

        @Schema(description = "Whether the plan is enabled for the public list and gifts; "
                + "null leaves it unchanged")
        Boolean enabled
) {
}
