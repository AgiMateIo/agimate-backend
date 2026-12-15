package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

@Schema(description = "Receive a paid plan as a one-time 30-day gift")
public record GiftUsagePlanRequest(
        @NotNull
        @Schema(description = "Paid plan chosen by the user; a system plan cannot be gifted")
        UUID planId
) {
}
