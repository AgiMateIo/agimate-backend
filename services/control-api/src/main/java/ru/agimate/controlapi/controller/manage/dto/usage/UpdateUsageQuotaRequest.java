package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Editing a quota's limit only. The scope, window and metric are the row's business key — changing
 * one of them means a different quota (delete + create).
 */
@Schema(description = "Update a quota's limit")
public record UpdateUsageQuotaRequest(
        @NotNull
        @Min(1)
        @Schema(description = "New limit per window in the metric's units")
        Long limitAmount
) {
}
