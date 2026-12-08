package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanCapSpec;

import java.math.BigDecimal;

/**
 * A cap on a slice of a plan: a model purpose ({@code resource=LLM}) or a connector tool
 * ({@code resource=TOOL}). The resource is mandatory because it is the slice's discriminator; a row
 * without it would be indistinguishable from the plan-wide limit.
 */
@Schema(description = "A cap on a model purpose or a connector tool")
public record PlanCapRequest(
        @NotNull
        @Schema(description = "Sliding window of the cap; the plan limit of that window bounds it")
        SlidingWindow window,

        @NotNull
        @DecimalMin("0.000001")
        @Schema(description = "Cap per window in points")
        BigDecimal limitPoints,

        @NotNull
        @Schema(description = "What the slice accounts for: LLM or TOOL")
        UsageResource resource,

        @Schema(description = "Purpose of a resource=LLM cap")
        String modelPurpose,

        @Schema(description = "Connector of a resource=TOOL cap")
        String connectorCode,

        @Schema(description = "Tool of a resource=TOOL cap")
        String toolName
) {
    public PlanCapSpec toSpec() {
        return new PlanCapSpec(window, limitPoints, resource, modelPurpose, connectorCode, toolName);
    }
}
