package ru.agimate.controlapi.controller.manage.dto.usage.reset;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import ru.agimate.controlapi.database.enums.ResetReason;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.util.UUID;

@Schema(description = "Issue a usage reset: a purchased five-hour reset or one from support")
public record CreateUsageResetRequest(
        @NotNull
        @Schema(description = "User whose window is reset")
        UUID userId,

        @NotNull
        @Schema(description = "Window to reset; a purchase only resets the five-hour one")
        UsageWindowKind window,

        @NotNull
        @Schema(description = "PURCHASE, SUPPORT or ADMIN; UPGRADE is issued by the platform only")
        ResetReason reason,

        @Schema(description = "Billing payment id; required for PURCHASE and the idempotency key "
                + "of the reset, forbidden otherwise")
        String externalRef
) {
}
