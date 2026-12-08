package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.SlidingWindow;

import java.util.UUID;

@Schema(description = "Quota on a platform provider")
public record UsageQuotaResponse(
        @Schema(description = "Quota ID")
        UUID id,

        @Schema(description = "Platform provider ID")
        UUID providerId,

        @Schema(description = "Sliding window ending now (UTC)")
        SlidingWindow window,

        @Schema(description = "Limit per window in points")
        long limitAmount
) {
    public static UsageQuotaResponse from(UsageQuota quota) {
        return new UsageQuotaResponse(
                quota.getId(),
                quota.getProviderId(),
                quota.getWindow(),
                quota.getLimitAmount());
    }
}
