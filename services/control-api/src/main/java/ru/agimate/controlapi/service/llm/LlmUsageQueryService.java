package ru.agimate.controlapi.service.llm;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.controller.manage.dto.llm.AgentLlmResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.LlmUsageResponse;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.UsageQuotaRepository;
import ru.agimate.controlapi.service.SystemSkillBootstrap;
import ru.agimate.controlapi.service.dto.llm.LlmUsageSnapshot;
import ru.agimate.controlapi.service.usage.UsageTotalsService;
import ru.agimate.controlapi.service.usage.UsageTotalsService.UsageSum;
import ru.agimate.controlapi.service.usage.UsageWindowService;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * A view of usage for the frontend («N of M left»), per provider and per anchored window. The
 * perspective depends on the provider's type: BYOK — the whole provider (the wallet's ceiling),
 * platform — the calling user. Every total comes from {@link UsageTotalsService}, the same
 * computation the quota check uses; the window start and its reset moment come from
 * {@link UsageWindowService}, so the view and the plan cannot show different moments.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LlmUsageQueryService {

    private final LlmProviderRepository llmProviderRepository;
    private final UsageQuotaRepository quotaRepository;
    private final UsageTotalsService totalsService;
    private final UsageWindowService windowService;
    private final Clock clock;

    public List<LlmUsageResponse> usageForUser(UUID userId) {
        List<Subject> subjects = subjects(userId);
        if (subjects.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<UsageQuota>> quotas = providerQuotas(subjects);
        Map<UsageWindowKind, Map<UUID, UsageSum>> totals = totalsByWindow(subjects, userId);
        Map<UsageWindowKind, WindowState> states = windowStates(userId);
        return subjects.stream()
                .map(subject -> toResponse(subject,
                        quotas.getOrDefault(subject.provider().getId(), List.of()), totals, states))
                .toList();
    }

    /**
     * The same computation as {@link #usageForUser(UUID)} mapped onto {@link LlmUsageSnapshot} — the
     * service-layer shape for consumers that must not depend on {@code controller/**} (the platform
     * connector's {@code get_llm_usage}).
     */
    public List<LlmUsageSnapshot> usageForUserSnapshot(UUID userId) {
        List<Subject> subjects = subjects(userId);
        if (subjects.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<UsageQuota>> quotas = providerQuotas(subjects);
        Map<UsageWindowKind, Map<UUID, UsageSum>> totals = totalsByWindow(subjects, userId);
        Map<UsageWindowKind, WindowState> states = windowStates(userId);
        return subjects.stream()
                .map(subject -> toSnapshot(subject,
                        quotas.getOrDefault(subject.provider().getId(), List.of()), totals, states))
                .toList();
    }

    /** One batched sum per window for every subject — the view is not worth two aggregates per row. */
    private Map<UsageWindowKind, Map<UUID, UsageSum>> totalsByWindow(List<Subject> subjects, UUID userId) {
        List<UUID> providerIds = subjects.stream().map(s -> s.provider().getId()).distinct().toList();
        Map<UsageWindowKind, Map<UUID, UsageSum>> totals = new EnumMap<>(UsageWindowKind.class);
        for (UsageWindowKind window : UsageWindowKind.values()) {
            totals.put(window, totalsService.totalsByProvider(userId, providerIds, window));
        }
        return totals;
    }

    /** One read for every subject: the window state is the same for all of the user's providers. */
    private Map<UsageWindowKind, WindowState> windowStates(UUID userId) {
        return windowService.states(userId, LocalDateTime.now(clock));
    }

    /** Each provider's quota rows, grouped by provider id. */
    private Map<UUID, List<UsageQuota>> providerQuotas(List<Subject> subjects) {
        List<UUID> providerIds = subjects.stream().map(s -> s.provider().getId()).distinct().toList();
        return quotaRepository.findAllByProviderIdIn(providerIds).stream()
                .collect(Collectors.groupingBy(UsageQuota::getProviderId));
    }

    /** Which subject each provider is asked about — the perspective the class comment describes. */
    private List<Subject> subjects(UUID userId) {
        List<Subject> subjects = new ArrayList<>();
        for (LlmProvider provider : llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(userId)) {
            subjects.add(new Subject(provider, AgentLlmResponse.Source.USER));
        }
        // Every enabled platform provider is its own subject: several vendors mean several budgets.
        llmProviderRepository
                .findAllByUserIdOrderByCreatedAtDesc(SystemSkillBootstrap.SYSTEM_USER_ID).stream()
                .filter(LlmProvider::isEnabled)
                .forEach(platform -> subjects.add(
                        new Subject(platform, AgentLlmResponse.Source.PLATFORM)));
        return subjects;
    }

    private List<WindowUsage> windows(Subject subject, List<UsageQuota> quotas,
                                      Map<UsageWindowKind, Map<UUID, UsageSum>> totals,
                                      Map<UsageWindowKind, WindowState> states) {
        UUID providerId = subject.provider().getId();
        List<WindowUsage> windows = new ArrayList<>();
        for (UsageWindowKind window : UsageWindowKind.values()) {
            UsageSum sum = totals.get(window).get(providerId);
            WindowState state = states.get(window);
            List<QuotaRemaining> remaining = quotas.stream()
                    .filter(quota -> quota.getWindow() == window)
                    .map(quota -> new QuotaRemaining(quota.getLimitAmount(),
                            remaining(quota, sum)))
                    .toList();
            windows.add(new WindowUsage(window,
                    state.active() ? state.openedAt() : null,
                    state.active() ? state.resetsAt() : null,
                    sum.points(), sum.tokens(), sum.requests(), remaining));
        }
        return windows;
    }

    /** The usage the quota compares against: a provider quota is measured in points. */
    private static BigDecimal remaining(UsageQuota quota, UsageSum sum) {
        return BigDecimal.valueOf(quota.getLimitAmount()).subtract(sum.points()).max(BigDecimal.ZERO);
    }

    private LlmUsageResponse toResponse(Subject subject, List<UsageQuota> quotas,
                                        Map<UsageWindowKind, Map<UUID, UsageSum>> totals,
                                        Map<UsageWindowKind, WindowState> states) {
        LlmProvider provider = subject.provider();
        return new LlmUsageResponse(
                subject.source() == AgentLlmResponse.Source.PLATFORM ? null : provider.getId(),
                provider.getName(), subject.source(),
                windows(subject, quotas, totals, states).stream()
                        .map(w -> new LlmUsageResponse.WindowUsage(w.window(), w.windowStart(),
                                w.resetAt(), w.points(), w.tokens(), w.requests(),
                                w.quotas().stream()
                                        .map(q -> new LlmUsageResponse.QuotaUsage(
                                                q.limitAmount(), q.remaining()))
                                        .toList()))
                        .toList());
    }

    private LlmUsageSnapshot toSnapshot(Subject subject, List<UsageQuota> quotas,
                                        Map<UsageWindowKind, Map<UUID, UsageSum>> totals,
                                        Map<UsageWindowKind, WindowState> states) {
        LlmProvider provider = subject.provider();
        return new LlmUsageSnapshot(
                subject.source() == AgentLlmResponse.Source.PLATFORM ? null : provider.getId(),
                provider.getName(), subject.source().name(),
                windows(subject, quotas, totals, states).stream()
                        .map(w -> new LlmUsageSnapshot.WindowUsage(w.window(), w.windowStart(),
                                w.points(), w.tokens(), w.requests(),
                                w.quotas().stream()
                                        .map(q -> new LlmUsageSnapshot.QuotaUsage(
                                                q.limitAmount(), q.remaining()))
                                        .toList()))
                        .toList());
    }

    private record Subject(LlmProvider provider, AgentLlmResponse.Source source) {
    }

    private record WindowUsage(UsageWindowKind window, LocalDateTime windowStart,
                               LocalDateTime resetAt, BigDecimal points, long tokens, long requests,
                               List<QuotaRemaining> quotas) {
    }

    private record QuotaRemaining(long limitAmount, BigDecimal remaining) {
    }
}
