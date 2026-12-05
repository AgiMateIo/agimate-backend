package ru.agimate.controlapi.service.dto.llm;

import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * LLM usage and remaining quota for one provider (sliding windows ending now, UTC) — the
 * service-layer shape of the controller's {@code LlmUsageResponse}, returned by
 * {@code LlmUsageQueryService.usageForUserSnapshot} so the connector layer does not depend on
 * {@code controller/**}. The perspective depends on the provider: BYOK — the whole provider,
 * platform — the calling user.
 *
 * @param llmProviderId provider id; null for the platform provider (not addressable by the user)
 * @param providerName  provider name
 * @param source        "USER" — own (BYOK) provider, usage of the whole provider;
 *                      "PLATFORM" — platform provider, usage of the current user
 * @param windows       the four sliding windows, each ending now
 */
public record LlmUsageSnapshot(
        UUID llmProviderId,
        String providerName,
        String source,
        List<WindowUsage> windows
) {

    /** Usage within one sliding window. */
    public record WindowUsage(
            SlidingWindow window,
            LocalDateTime windowStart,
            BigDecimal points,
            long tokens,
            long requests,
            List<QuotaUsage> quotas
    ) {
    }

    /** Remaining of one of the provider's quotas in this window. */
    public record QuotaUsage(
            QuotaMetric metric,
            long limitAmount,
            BigDecimal remaining
    ) {
    }
}
