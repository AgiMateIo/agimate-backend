package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import ru.agimate.controlapi.database.enums.SlidingWindow;

import java.util.UUID;

/**
 * A quota bounds one platform provider's wallet. Resource limits are the plan's caps, so a quota row
 * no longer carries a resource shape.
 */
@Schema(description = "Create a quota on a platform provider")
public record CreateUsageQuotaRequest(
        @NotNull
        @Schema(description = "Platform provider whose wallet the quota bounds")
        UUID providerId,

        @NotNull
        @Schema(description = "Sliding window ending now (UTC)")
        SlidingWindow window,

        @NotNull
        @Min(1)
        @Schema(description = "Limit per window in points")
        Long limitAmount
) {
}
