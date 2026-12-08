package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.projections.ProviderUsageSumProjection;
import ru.agimate.controlapi.database.projections.UsageSumProjection;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The spend of a provider wallet over an anchored window, summed from the balance rows the meter
 * writes. The rows are already window-scoped, so the sum needs no time bound. A window that is not
 * open contributes nothing: its spend is past the reset and must not keep blocking.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageTotalsService {

    private final UsageBalanceRepository balanceRepository;
    private final UsageWindowService windowService;
    private final Clock clock;

    public record UsageSum(BigDecimal points, long tokens, long requests) {

        static final UsageSum ZERO = new UsageSum(BigDecimal.ZERO, 0, 0);

        UsageSum plus(UsageSum other) {
            return new UsageSum(points.add(other.points()), tokens + other.tokens(),
                    requests + other.requests());
        }
    }

    public UsageSum totals(UUID providerId, UUID userId, UsageWindowKind window) {
        if (!windowService.states(userId, LocalDateTime.now(clock)).get(window).active()) {
            return UsageSum.ZERO;
        }
        return sum(balanceRepository.sumByProvider(userId, providerId, window));
    }

    private static UsageSum sum(UsageSumProjection projection) {
        return new UsageSum(projection.getPoints(), projection.getTokens(), projection.getRequests());
    }

    /**
     * The same window sum, grouped by provider, for the usage view: one query for every subject. A
     * requested provider with no rows is present with {@link UsageSum#ZERO}.
     */
    public Map<UUID, UsageSum> totalsByProvider(UUID userId, Collection<UUID> providerIds,
                                                UsageWindowKind window) {
        if (providerIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UsageSum> totals = new HashMap<>();
        providerIds.forEach(id -> totals.put(id, UsageSum.ZERO));
        if (!windowService.states(userId, LocalDateTime.now(clock)).get(window).active()) {
            return totals;
        }
        merge(totals, balanceRepository.sumByProviders(userId, providerIds, window));
        return totals;
    }

    private static void merge(Map<UUID, UsageSum> totals, List<ProviderUsageSumProjection> rows) {
        for (ProviderUsageSumProjection row : rows) {
            totals.merge(row.getProviderId(),
                    new UsageSum(row.getPoints(), row.getTokens(), row.getRequests()), UsageSum::plus);
        }
    }
}
