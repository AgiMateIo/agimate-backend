package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.projections.UsageSumProjection;
import ru.agimate.controlapi.database.repositories.LlmUsageLogRepository;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;
import ru.agimate.controlapi.service.usage.QuotaScope.LlmScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ProviderScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ToolScope;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * The exact total of a scope over a sliding window: whole 3-hour buckets {@code [firstFullBucket,
 * currentBucket]} plus the journal tail {@code [start, firstFullBucket)} that no bucket covers. The
 * current bucket is included because {@link UsageMeter} upserts it in the same transaction as the
 * journal row, so it is exact through "now"; an aligned window has no tail and costs one query.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageTotalsService {

    private final UsageCounterRepository counterRepository;
    private final LlmUsageLogRepository logRepository;
    private final PlatformLlmProviders platformLlmProviders;
    private final Clock clock;

    public record UsageSum(BigDecimal points, long tokens, long requests) {

        static final UsageSum ZERO = new UsageSum(BigDecimal.ZERO, 0, 0);

        UsageSum plus(UsageSum other) {
            return new UsageSum(points.add(other.points()), tokens + other.tokens(),
                    requests + other.requests());
        }
    }

    /**
     * The LLM scope has no provider of its own: it is summed over the enabled platform providers,
     * and an empty set is {@link UsageSum#ZERO} without a query — a native {@code IN (:ids)} would
     * render {@code IN ()}.
     */
    public UsageSum totals(QuotaScope scope, UUID userId, SlidingWindow window) {
        List<UUID> platformProviders = scope instanceof LlmScope
                ? platformLlmProviders.enabledProviderIds() : List.of();
        if (scope instanceof LlmScope && platformProviders.isEmpty()) {
            return UsageSum.ZERO;
        }
        WindowBounds bounds = WindowBounds.of(LocalDateTime.now(clock), window.duration());
        UsageSum buckets = buckets(scope, platformProviders, userId, bounds);
        return bounds.aligned() ? buckets : buckets.plus(tail(scope, platformProviders, userId, bounds));
    }

    private UsageSum buckets(QuotaScope scope, List<UUID> platformProviders, UUID userId,
                             WindowBounds bounds) {
        return switch (scope) {
            case ProviderScope s -> sum(counterRepository.sumByProvider(
                    userId, s.providerId(), bounds.firstFullBucket(), bounds.currentBucket()));
            case LlmScope s -> sum(counterRepository.sumByLlmPurpose(
                    userId, s.purpose().name(), platformProviders,
                    bounds.firstFullBucket(), bounds.currentBucket()));
            case ToolScope s -> sum(counterRepository.sumByTool(
                    userId, s.connectorCode(), s.toolName(),
                    bounds.firstFullBucket(), bounds.currentBucket()));
        };
    }

    /** The journal is read half-open: {@code created_at >= start AND created_at < firstFullBucket}. */
    private UsageSum tail(QuotaScope scope, List<UUID> platformProviders, UUID userId,
                          WindowBounds bounds) {
        return switch (scope) {
            case ProviderScope s -> sum(logRepository.sumByProvider(
                    userId, s.providerId(), bounds.start(), bounds.firstFullBucket()));
            case LlmScope s -> sum(logRepository.sumByLlmPurpose(
                    userId, s.purpose().name(), platformProviders,
                    bounds.start(), bounds.firstFullBucket()));
            case ToolScope s -> sum(logRepository.sumByTool(
                    userId, s.connectorCode(), s.toolName(), bounds.start(), bounds.firstFullBucket()));
        };
    }

    private static UsageSum sum(UsageSumProjection projection) {
        return new UsageSum(projection.getPoints(), projection.getTokens(), projection.getRequests());
    }
}
