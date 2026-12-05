package ru.agimate.controlapi.service.llm;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.controller.manage.dto.llm.AgentLlmResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.LlmUsageResponse;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.LlmQuota;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.LlmQuotaRepository;
import ru.agimate.controlapi.service.SystemSkillBootstrap;
import ru.agimate.controlapi.service.dto.llm.LlmUsageSnapshot;
import ru.agimate.controlapi.service.usage.UsageTotalsService;
import ru.agimate.controlapi.service.usage.UsageTotalsService.UsageSum;
import ru.agimate.controlapi.service.usage.WindowBounds;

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
 * A view of usage for the frontend («N of M left»), per provider and per sliding window. The
 * perspective depends on the provider's type: BYOK — the whole provider (the wallet's ceiling),
 * platform — the calling user. Every total comes from {@link UsageTotalsService}, the same
 * computation the quota check uses; the legacy {@code llm_usage_counters} table is not read at all.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LlmUsageQueryService {

    private final LlmProviderRepository llmProviderRepository;
    private final LlmQuotaRepository quotaRepository;
    private final UsageTotalsService totalsService;
    private final Clock clock;

    public List<LlmUsageResponse> usageForUser(UUID userId) {
        List<Subject> subjects = subjects(userId);
        if (subjects.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<LlmQuota>> quotas = providerQuotas(subjects);
        Map<SlidingWindow, Map<UUID, UsageSum>> totals = totalsByWindow(subjects, userId);
        return subjects.stream()
                .map(subject -> toResponse(subject,
                        quotas.getOrDefault(subject.provider().getId(), List.of()), totals))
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
        Map<UUID, List<LlmQuota>> quotas = providerQuotas(subjects);
        Map<SlidingWindow, Map<UUID, UsageSum>> totals = totalsByWindow(subjects, userId);
        return subjects.stream()
                .map(subject -> toSnapshot(subject,
                        quotas.getOrDefault(subject.provider().getId(), List.of()), totals))
                .toList();
    }

    /** One batched sum per window for every subject — the view is not worth two aggregates per row. */
    private Map<SlidingWindow, Map<UUID, UsageSum>> totalsByWindow(List<Subject> subjects, UUID userId) {
        List<UUID> providerIds = subjects.stream().map(s -> s.provider().getId()).distinct().toList();
        Map<SlidingWindow, Map<UUID, UsageSum>> totals = new EnumMap<>(SlidingWindow.class);
        for (SlidingWindow window : SlidingWindow.values()) {
            totals.put(window, totalsService.totalsByProvider(userId, providerIds, window));
        }
        return totals;
    }

    /** Quotas are templates without a subject: the provider's non-AGENT rows bound every subject. */
    private Map<UUID, List<LlmQuota>> providerQuotas(List<Subject> subjects) {
        List<UUID> providerIds = subjects.stream().map(s -> s.provider().getId()).distinct().toList();
        return quotaRepository.findAllByLlmProviderIdIn(providerIds).stream()
                .filter(quota -> quota.getLlmProviderId() != null)
                .filter(quota -> quota.getSubjectKind() != null
                        && quota.getSubjectKind() != UsageSubjectKind.AGENT)
                .collect(Collectors.groupingBy(LlmQuota::getLlmProviderId));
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

    private List<WindowUsage> windows(Subject subject, List<LlmQuota> quotas,
                                      Map<SlidingWindow, Map<UUID, UsageSum>> totals) {
        LocalDateTime now = LocalDateTime.now(clock);
        UUID providerId = subject.provider().getId();
        List<WindowUsage> windows = new ArrayList<>();
        for (SlidingWindow window : SlidingWindow.values()) {
            UsageSum sum = totals.get(window).get(providerId);
            List<QuotaRemaining> remaining = quotas.stream()
                    .filter(quota -> quota.getWindow() == window)
                    .map(quota -> new QuotaRemaining(quota.getMetric(), quota.getLimitAmount(),
                            remaining(quota, sum)))
                    .toList();
            windows.add(new WindowUsage(window, WindowBounds.of(now, window.duration()).start(),
                    sum.points(), sum.tokens(), sum.requests(), remaining));
        }
        return windows;
    }

    /** The usage the quota compares against, in the quota's own units. */
    private static BigDecimal remaining(LlmQuota quota, UsageSum sum) {
        BigDecimal used = quota.getMetric() == QuotaMetric.TOKENS
                ? BigDecimal.valueOf(sum.tokens()) : sum.points();
        return BigDecimal.valueOf(quota.getLimitAmount()).subtract(used).max(BigDecimal.ZERO);
    }

    private LlmUsageResponse toResponse(Subject subject, List<LlmQuota> quotas,
                                        Map<SlidingWindow, Map<UUID, UsageSum>> totals) {
        LlmProvider provider = subject.provider();
        return new LlmUsageResponse(
                subject.source() == AgentLlmResponse.Source.PLATFORM ? null : provider.getId(),
                provider.getName(), subject.source(),
                windows(subject, quotas, totals).stream()
                        .map(w -> new LlmUsageResponse.WindowUsage(w.window(), w.windowStart(),
                                w.points(), w.tokens(), w.requests(),
                                w.quotas().stream()
                                        .map(q -> new LlmUsageResponse.QuotaUsage(
                                                q.metric(), q.limitAmount(), q.remaining()))
                                        .toList()))
                        .toList());
    }

    private LlmUsageSnapshot toSnapshot(Subject subject, List<LlmQuota> quotas,
                                        Map<SlidingWindow, Map<UUID, UsageSum>> totals) {
        LlmProvider provider = subject.provider();
        return new LlmUsageSnapshot(
                subject.source() == AgentLlmResponse.Source.PLATFORM ? null : provider.getId(),
                provider.getName(), subject.source().name(),
                windows(subject, quotas, totals).stream()
                        .map(w -> new LlmUsageSnapshot.WindowUsage(w.window(), w.windowStart(),
                                w.points(), w.tokens(), w.requests(),
                                w.quotas().stream()
                                        .map(q -> new LlmUsageSnapshot.QuotaUsage(
                                                q.metric(), q.limitAmount(), q.remaining()))
                                        .toList()))
                        .toList());
    }

    private record Subject(LlmProvider provider, AgentLlmResponse.Source source) {
    }

    private record WindowUsage(SlidingWindow window, LocalDateTime windowStart, BigDecimal points,
                               long tokens, long requests, List<QuotaRemaining> quotas) {
    }

    private record QuotaRemaining(QuotaMetric metric, long limitAmount, BigDecimal remaining) {
    }
}
