package ru.agimate.controlapi.service.dto.llm;

import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * LLM usage for one provider (anchored windows, UTC) — the
 * service-layer shape of the controller's {@code LlmUsageResponse}, returned by
 * {@code LlmUsageQueryService.usageForUserSnapshot} so the connector layer does not depend on
 * {@code controller/**}. The perspective depends on the provider: BYOK — the whole provider,
 * platform — the calling user.
 *
 * @param llmProviderId provider id; null for the platform provider (not addressable by the user)
 * @param providerName  provider name
 * @param source        "USER" — own (BYOK) provider, usage of the whole provider;
 *                      "PLATFORM" — platform provider, usage of the current user
 * @param windows       the two anchored windows
 */
public record LlmUsageSnapshot(
        UUID llmProviderId,
        String providerName,
        String source,
        List<WindowUsage> windows
) {

    /** Usage within one anchored window; both bounds are null when the window is not open. */
    public record WindowUsage(
            UsageWindowKind window,
            LocalDateTime windowStart,
            LocalDateTime resetAt,
            BigDecimal points,
            long tokens,
            long requests
    ) {
    }
}
