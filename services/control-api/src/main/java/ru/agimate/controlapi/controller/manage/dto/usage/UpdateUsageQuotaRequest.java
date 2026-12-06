package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Editing a quota's limit only. The scope and window are the row's business key — changing
 * either means another quota (delete and create).
 */
@Schema(description = "Update a quota's limit")
public record UpdateUsageQuotaRequest(
        @NotNull
        @Min(1)
        @Schema(description = "New limit per window in points")
        Long limitAmount
) {
}
