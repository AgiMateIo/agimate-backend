package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.math.BigDecimal;

@Schema(description = "A cap on a model purpose or a connector tool")
public record PlanCapResponse(
        @Schema(description = "Sliding window of the cap")
        SlidingWindow window,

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
    public static PlanCapResponse from(UsagePlanLimit cap) {
        return new PlanCapResponse(cap.getWindow(), cap.getLimitPoints(), cap.getResource(),
                cap.getModelPurpose(), cap.getConnectorCode(), cap.getToolName());
    }
}
