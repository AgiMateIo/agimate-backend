package ru.agimate.controlapi.service.llm;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.controller.manage.dto.llm.AgentLlmResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.LlmUsageResponse;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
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

/**
 * A view of provider usage: spend per provider and per anchored window. The perspective depends on
 * the provider's type: BYOK — the whole provider, platform — the calling user. Every total comes
 * from {@link UsageTotalsService}; the window start and its reset moment come from
 * {@link UsageWindowService}, so the view and the plan cannot show different moments.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LlmUsageQueryService {

    private final LlmProviderRepository llmProviderRepository;
    private final UsageTotalsService totalsService;
    private final UsageWindowService windowService;
    private final Clock clock;

    public List<LlmUsageResponse> usageForUser(UUID userId) {
        List<Subject> subjects = subjects(userId);
        if (subjects.isEmpty()) {
            return List.of();
        }
        Map<UsageWindowKind, Map<UUID, UsageSum>> totals = totalsByWindow(subjects, userId);
        Map<UsageWindowKind, WindowState> states = windowStates(userId);
        return subjects.stream()
                .map(subject -> toResponse(subject, totals, states))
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
        Map<UsageWindowKind, Map<UUID, UsageSum>> totals = totalsByWindow(subjects, userId);
        Map<UsageWindowKind, WindowState> states = windowStates(userId);
        return subjects.stream()
                .map(subject -> toSnapshot(subject, totals, states))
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

    /** Which subject each provider is asked about — the perspective the class comment describes. */
    private List<Subject> subjects(UUID userId) {
        List<Subject> subjects = new ArrayList<>();
        for (LlmProvider provider : llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(userId)) {
            subjects.add(new Subject(provider, AgentLlmResponse.Source.USER));
        }
        // Every enabled platform provider is its own subject: several vendors are several subjects.
        llmProviderRepository
                .findAllByUserIdOrderByCreatedAtDesc(SystemSkillBootstrap.SYSTEM_USER_ID).stream()
                .filter(LlmProvider::isEnabled)
                .forEach(platform -> subjects.add(
                        new Subject(platform, AgentLlmResponse.Source.PLATFORM)));
        return subjects;
    }

    private List<WindowUsage> windows(Subject subject,
                                      Map<UsageWindowKind, Map<UUID, UsageSum>> totals,
                                      Map<UsageWindowKind, WindowState> states) {
        UUID providerId = subject.provider().getId();
        List<WindowUsage> windows = new ArrayList<>();
        for (UsageWindowKind window : UsageWindowKind.values()) {
            UsageSum sum = totals.get(window).get(providerId);
            WindowState state = states.get(window);
            windows.add(new WindowUsage(window,
                    state.active() ? state.openedAt() : null,
                    state.active() ? state.resetsAt() : null,
                    sum.points(), sum.tokens(), sum.requests()));
        }
        return windows;
    }

    private LlmUsageResponse toResponse(Subject subject,
                                        Map<UsageWindowKind, Map<UUID, UsageSum>> totals,
                                        Map<UsageWindowKind, WindowState> states) {
        LlmProvider provider = subject.provider();
        return new LlmUsageResponse(
                subject.source() == AgentLlmResponse.Source.PLATFORM ? null : provider.getId(),
                provider.getName(), subject.source(),
                windows(subject, totals, states).stream()
                        .map(w -> new LlmUsageResponse.WindowUsage(w.window(), w.windowStart(),
                                w.resetAt(), w.points(), w.tokens(), w.requests()))
                        .toList());
    }

    private LlmUsageSnapshot toSnapshot(Subject subject,
                                        Map<UsageWindowKind, Map<UUID, UsageSum>> totals,
                                        Map<UsageWindowKind, WindowState> states) {
        LlmProvider provider = subject.provider();
        return new LlmUsageSnapshot(
                subject.source() == AgentLlmResponse.Source.PLATFORM ? null : provider.getId(),
                provider.getName(), subject.source().name(),
                windows(subject, totals, states).stream()
                        .map(w -> new LlmUsageSnapshot.WindowUsage(w.window(), w.windowStart(),
                                w.resetAt(), w.points(), w.tokens(), w.requests()))
                        .toList());
    }

    private record Subject(LlmProvider provider, AgentLlmResponse.Source source) {
    }

    private record WindowUsage(UsageWindowKind window, LocalDateTime windowStart,
                               LocalDateTime resetAt, BigDecimal points, long tokens,
                               long requests) {
    }
}
