package ru.agimate.controlapi.controller.manage.dto.llm;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Schema(description = "LLM usage and remaining quota for one provider (anchored windows, UTC)")
public record LlmUsageResponse(
        @Schema(description = "Provider ID; null for the platform provider (not addressable)")
        UUID llmProviderId,

        @Schema(description = "Provider name")
        String providerName,

        @Schema(description = "USER — own (BYOK) provider, usage of the whole provider; "
                + "PLATFORM — platform provider, usage of the current user")
        AgentLlmResponse.Source source,

        @Schema(description = "The two anchored windows")
        List<WindowUsage> windows
) {
    @Schema(description = "Usage within one window")
    public record WindowUsage(
            @Schema(description = "Window kind")
            UsageWindowKind window,

            @Schema(description = "Window start — the anchor of the window (UTC); "
                    + "null when the window is not open")
            LocalDateTime windowStart,

            @Schema(description = "The moment the window resets (UTC); "
                    + "null when the window is not open")
            LocalDateTime resetAt,

            @Schema(description = "Points spent in the window")
            BigDecimal points,

            @Schema(description = "Tokens used (input + output + cache_write)")
            long tokens,

            @Schema(description = "LLM calls in the window")
            long requests,

            @Schema(description = "The provider's quotas of this window; empty when none is set")
            List<QuotaUsage> quotas
    ) {
    }

    @Schema(description = "Remaining of one of the provider's quotas in this window")
    public record QuotaUsage(
            @Schema(description = "Quota limit per window, in points")
            long limitAmount,

            @Schema(description = "max(0, limit - used) in points")
            BigDecimal remaining
    ) {
    }
}
