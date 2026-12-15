package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService;

import java.util.List;
import java.util.UUID;

@Schema(description = "A tariff plan with its limits, caps and explicit assignment count")
public record UsagePlanResponse(
        @Schema(description = "Plan ID")
        UUID id,

        @Schema(description = "Stable identifier")
        String code,

        @Schema(description = "Human-readable name")
        String name,

        @Schema(description = "Whether the plan is a system plan; a system plan cannot be deleted")
        boolean system,

        @Schema(description = "Whether the plan is offered publicly and can be gifted")
        boolean enabled,

        @Schema(description = "The two window limits")
        PlanLimitsResponse limits,

        @Schema(description = "Caps of the slices")
        List<PlanCapResponse> caps,

        @Schema(description = "Number of explicit assignments; users on free are not counted")
        long assignments,

        @Schema(description = "Days without an authorized call before jobs and triggers are "
                + "suspended; null disables")
        Integer inactivityDays
) {
    public static UsagePlanResponse from(UsagePlanService.PlanView view) {
        return new UsagePlanResponse(
                view.plan().getId(),
                view.plan().getCode(),
                view.plan().getName(),
                view.plan().isSystem(),
                view.plan().isEnabled(),
                PlanLimitsResponse.from(view.limits()),
                view.caps().stream().map(PlanCapResponse::from).toList(),
                view.assignments(),
                view.plan().getInactivityDays());
    }
}
