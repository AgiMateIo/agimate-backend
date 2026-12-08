package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

@Schema(description = "Assign a plan to a user")
public record AssignUsagePlanRequest(
        @NotNull
        @Schema(description = "Plan to assign; a user without an assignment is on the system free plan")
        UUID planId
) {
}
