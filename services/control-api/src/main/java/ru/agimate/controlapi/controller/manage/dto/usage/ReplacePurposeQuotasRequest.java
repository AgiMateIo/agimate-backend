package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;

import java.util.List;

/**
 * The purpose's whole quota set. Rows missing from the list are removed, so an empty list means «no
 * limits» — the same as the DELETE at the collection level.
 */
@Schema(description = "Replace the quota set of a model purpose")
public record ReplacePurposeQuotasRequest(
        @NotNull
        @Size(max = 8)
        @Schema(description = "At most one row per window and metric")
        List<@Valid QuotaSpecRequest> quotas
) {
    @Schema(description = "One sliding-window limit")
    public record QuotaSpecRequest(
            @NotNull
            @Schema(description = "Sliding window ending now (UTC)")
            SlidingWindow window,

            @NotNull
            @Schema(description = "Metric: POINTS — money spent, TOKENS — raw tokens")
            QuotaMetric metric,

            @NotNull
            @Min(1)
            @Schema(description = "Limit per window in the metric's units")
            Long limitAmount
    ) {
    }
}
