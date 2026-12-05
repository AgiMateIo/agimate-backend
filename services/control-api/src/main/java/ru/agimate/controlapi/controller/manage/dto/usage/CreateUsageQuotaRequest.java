package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.util.UUID;

/**
 * A quota bounds one scope: either a provider ({@code providerId}) or a resource — a model purpose
 * ({@code resource=LLM}, {@code modelPurpose}) or a connector tool ({@code resource=TOOL},
 * {@code connectorCode}+{@code toolName}). The two are mutually exclusive and the service refuses a
 * mixed or incomplete shape with 400.
 */
@Schema(description = "Create a quota on a provider, a model purpose or a tool")
public record CreateUsageQuotaRequest(
        @Schema(description = "Provider scope: the provider's wallet ceiling (BYOK, or a platform "
                + "provider for an admin)")
        UUID providerId,

        @Schema(description = "Resource scope: LLM — a model purpose, TOOL — a connector tool")
        UsageResource resource,

        @Schema(description = "Purpose of a resource=LLM quota")
        LlmPurpose modelPurpose,

        @Schema(description = "Connector of a resource=TOOL quota")
        String connectorCode,

        @Schema(description = "Tool of a resource=TOOL quota")
        String toolName,

        @NotNull
        @Schema(description = "Metric: POINTS — money spent, TOKENS — raw tokens")
        QuotaMetric metric,

        @NotNull
        @Schema(description = "Sliding window ending now (UTC)")
        SlidingWindow window,

        @NotNull
        @Min(1)
        @Schema(description = "Limit per window in the metric's units")
        Long limitAmount
) {
}
