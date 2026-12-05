package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.util.UUID;

@Schema(description = "Quota on a provider, a model purpose or a tool")
public record UsageQuotaResponse(
        @Schema(description = "Quota ID")
        UUID id,

        @Schema(description = "Provider ID for a provider quota; null for a resource quota")
        UUID providerId,

        @Schema(description = "Resource for a resource quota; null for a provider quota")
        UsageResource resource,

        @Schema(description = "Purpose of a resource=LLM quota")
        String modelPurpose,

        @Schema(description = "Connector of a resource=TOOL quota")
        String connectorCode,

        @Schema(description = "Tool of a resource=TOOL quota")
        String toolName,

        @Schema(description = "Metric: POINTS — money spent, TOKENS — raw tokens")
        QuotaMetric metric,

        @Schema(description = "Sliding window ending now (UTC)")
        SlidingWindow window,

        @Schema(description = "Limit per window in the metric's units")
        long limitAmount
) {
    public static UsageQuotaResponse from(UsageQuota quota) {
        return new UsageQuotaResponse(
                quota.getId(),
                quota.getProviderId(),
                quota.getResource(),
                // Stored text, not a parsed enum: a corrupt purpose is displayed as-is instead of
                // failing the whole listing.
                quota.getModelPurpose(),
                quota.getConnectorCode(),
                quota.getToolName(),
                quota.getMetric(),
                quota.getWindow(),
                quota.getLimitAmount());
    }
}
