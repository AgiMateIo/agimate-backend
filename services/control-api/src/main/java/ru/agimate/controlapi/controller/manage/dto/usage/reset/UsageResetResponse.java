package ru.agimate.controlapi.controller.manage.dto.usage.reset;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.time.LocalDateTime;

@Schema(description = "Result of a usage reset")
public record UsageResetResponse(
        @Schema(description = "False when the external reference was already recorded; the window "
                + "was not shifted again")
        boolean applied,

        @Schema(description = "The window the reset applies to")
        UsageWindowKind window,

        @Schema(description = "Moment the window resets next, in UTC; null when the purchase was a "
                + "retry and the window is not open")
        LocalDateTime resetsAt
) {
}
