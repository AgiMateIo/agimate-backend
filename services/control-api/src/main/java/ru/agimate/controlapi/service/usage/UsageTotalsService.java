package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.projections.ProviderUsageSumProjection;
import ru.agimate.controlapi.database.projections.UsageSumProjection;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The exact total of a provider's spend over a sliding window: whole 3-hour buckets
 * {@code [firstFullBucket, currentBucket]} plus the journal tail {@code [start, firstFullBucket)}
 * that no bucket covers. The current bucket is included because {@link UsageMeter} upserts it in
 * the same transaction as the journal row, so it is exact through "now"; an aligned window has no
 * tail and costs one query.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageTotalsService {

    private final UsageCounterRepository counterRepository;
    private final UsageLogRepository logRepository;
    private final Clock clock;

    public record UsageSum(BigDecimal points, long tokens, long requests) {

        static final UsageSum ZERO = new UsageSum(BigDecimal.ZERO, 0, 0);

        UsageSum plus(UsageSum other) {
            return new UsageSum(points.add(other.points()), tokens + other.tokens(),
                    requests + other.requests());
        }
    }

    public UsageSum totals(UUID providerId, UUID userId, UsageWindowKind window) {
        WindowBounds bounds = WindowBounds.of(LocalDateTime.now(clock), window.duration());
        UsageSum buckets = sum(counterRepository.sumByProvider(
                userId, providerId, bounds.firstFullBucket(), bounds.currentBucket()));
        if (bounds.aligned()) {
            return buckets;
        }
        return buckets.plus(sum(logRepository.sumByProvider(
                userId, providerId, bounds.start(), bounds.firstFullBucket())));
    }

    private static UsageSum sum(UsageSumProjection projection) {
        return new UsageSum(projection.getPoints(), projection.getTokens(), projection.getRequests());
    }

    /**
     * The same provider-scoped window sum, grouped by provider, for the usage view: one bucket query
     * and at most one journal-tail query for every subject instead of two per subject. A requested
     * provider with no rows is present with {@link UsageSum#ZERO}.
     */
    public Map<UUID, UsageSum> totalsByProvider(UUID userId, Collection<UUID> providerIds,
                                                UsageWindowKind window) {
        if (providerIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UsageSum> totals = new HashMap<>();
        providerIds.forEach(id -> totals.put(id, UsageSum.ZERO));
        WindowBounds bounds = WindowBounds.of(LocalDateTime.now(clock), window.duration());
        merge(totals, counterRepository.sumByProviders(userId, providerIds, UsageResource.LLM,
                bounds.firstFullBucket(), bounds.currentBucket()));
        if (!bounds.aligned()) {
            merge(totals, logRepository.sumByProviders(userId, providerIds, UsageResource.LLM,
                    bounds.start(), bounds.firstFullBucket()));
        }
        return totals;
    }

    private static void merge(Map<UUID, UsageSum> totals, List<ProviderUsageSumProjection> rows) {
        for (ProviderUsageSumProjection row : rows) {
            totals.merge(row.getProviderId(),
                    new UsageSum(row.getPoints(), row.getTokens(), row.getRequests()), UsageSum::plus);
        }
    }
}
