package ru.agimate.controlapi.controller.publicapi.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanView;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Schema(description = "A public tariff plan with its limits and caps; prices are owned by the frontend")
public record PublicUsagePlanResponse(
        @Schema(description = "Plan ID")
        UUID id,

        @Schema(description = "Stable identifier")
        String code,

        @Schema(description = "Human-readable name")
        String name,

        @Schema(description = "The two window limits")
        Limits limits,

        @Schema(description = "Caps of the slices")
        List<Cap> caps
) {

    @Schema(description = "The two window limits of a plan")
    public record Limits(
            @Schema(description = "Points per five-hour window")
            BigDecimal fiveHours,

            @Schema(description = "Points per weekly window")
            BigDecimal week
    ) {
    }

    @Schema(description = "A cap on a model purpose or a connector tool")
    public record Cap(
            @Schema(description = "Window of the cap")
            UsageWindowKind window,

            @Schema(description = "Cap per window in points")
            BigDecimal limitPoints,

            @Schema(description = "What the slice accounts for: LLM or TOOL")
            UsageResource resource,

            @Schema(description = "Purpose of a resource=LLM cap")
            String modelPurpose,

            @Schema(description = "Connector of a resource=TOOL cap")
            String connectorCode,

            @Schema(description = "Tool of a resource=TOOL cap")
            String toolName
    ) {
    }

    public static PublicUsagePlanResponse from(PlanView view) {
        return new PublicUsagePlanResponse(
                view.plan().getId(),
                view.plan().getCode(),
                view.plan().getName(),
                new Limits(view.limits().fiveHours(), view.limits().week()),
                view.caps().stream()
                        .map(PublicUsagePlanResponse::cap)
                        .toList());
    }

    private static Cap cap(UsagePlanLimit cap) {
        return new Cap(cap.getWindow(), cap.getLimitPoints(), cap.getResource(),
                cap.getModelPurpose(), cap.getConnectorCode(), cap.getToolName());
    }
}
