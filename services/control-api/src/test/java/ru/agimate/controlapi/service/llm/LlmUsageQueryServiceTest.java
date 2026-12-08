package ru.agimate.controlapi.service.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.controller.manage.dto.llm.AgentLlmResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.LlmUsageResponse;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.LlmProviderType;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.UsageQuotaRepository;
import ru.agimate.controlapi.service.SystemSkillBootstrap;
import ru.agimate.controlapi.service.usage.UsageTotalsService;
import ru.agimate.controlapi.service.usage.UsageTotalsService.UsageSum;
import ru.agimate.controlapi.service.usage.UsageWindowService;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("LlmUsageQueryService — вью расхода поверх строк баланса и состояния окон")
class LlmUsageQueryServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 10, 30);
    private static final LocalDateTime FIVE_OPENED = LocalDateTime.of(2026, 12, 5, 8, 0);
    private static final LocalDateTime FIVE_RESET = FIVE_OPENED.plusHours(5);
    private static final LocalDateTime WEEK_OPENED = LocalDateTime.of(2026, 11, 30, 10, 30);
    private static final LocalDateTime WEEK_RESET = WEEK_OPENED.plusDays(7);

    @Mock
    private LlmProviderRepository llmProviderRepository;
    @Mock
    private UsageQuotaRepository quotaRepository;
    @Mock
    private UsageTotalsService totalsService;
    @Mock
    private UsageWindowService windowService;

    private LlmUsageQueryService service() {
        return new LlmUsageQueryService(llmProviderRepository, quotaRepository, totalsService,
                windowService, Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    private static UsageSum zero() {
        return new UsageSum(BigDecimal.ZERO, 0, 0);
    }

    /** One provider's totals by window with the given non-zero window. */
    private static Map<UsageWindowKind, UsageSum> totalsOf(UsageWindowKind window, UsageSum sum) {
        Map<UsageWindowKind, UsageSum> byWindow = new EnumMap<>(UsageWindowKind.class);
        for (UsageWindowKind w : UsageWindowKind.values()) {
            byWindow.put(w, zero());
        }
        byWindow.put(window, sum);
        return byWindow;
    }

    /**
     * Stubs the batched reads: one call per window, carrying every subject's provider id. Any other
     * shape of the call (per-subject, or a different id list) stays unstubbed and fails the test.
     */
    private void stubTotals(List<UUID> providerIds, Map<UUID, Map<UsageWindowKind, UsageSum>> byProvider) {
        for (UsageWindowKind window : UsageWindowKind.values()) {
            Map<UUID, UsageSum> byWindow = new HashMap<>();
            for (UUID id : providerIds) {
                byWindow.put(id, byProvider.get(id).get(window));
            }
            when(totalsService.totalsByProvider(USER_ID, providerIds, window)).thenReturn(byWindow);
        }
    }

    private void givenActiveWindows() {
        when(windowService.states(USER_ID, NOW)).thenReturn(Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowState(FIVE_OPENED, FIVE_RESET, true),
                UsageWindowKind.WEEK, new WindowState(WEEK_OPENED, WEEK_RESET, true)));
    }

    private static LlmProvider provider(UUID userId, UUID id, String name) {
        return LlmProvider.builder().id(id).userId(userId).name(name)
                .providerType(LlmProviderType.OPENAI_COMPATIBLE).enabled(true).build();
    }

    private static LlmUsageResponse.WindowUsage window(LlmUsageResponse usage, UsageWindowKind kind) {
        return usage.windows().stream().filter(w -> w.window() == kind).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("BYOK — перспектива USER, якорь и момент сброса; платформенный не адресуем")
    void buildsBothPerspectives() {
        UUID byokId = UUID.randomUUID();
        UUID platformId = UUID.randomUUID();
        LlmProvider byok = provider(USER_ID, byokId, "my-openrouter");
        LlmProvider platform = provider(SystemSkillBootstrap.SYSTEM_USER_ID, platformId, "platform");
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of(byok));
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of(platform));
        when(quotaRepository.findAllByProviderIdIn(any())).thenReturn(List.of(
                UsageQuota.builder().providerId(byokId)
                        .window(UsageWindowKind.FIVE_HOURS).limitAmount(100L).build(),
                UsageQuota.builder().providerId(platformId)
                        .window(UsageWindowKind.WEEK).limitAmount(500L).build()));
        stubTotals(List.of(byokId, platformId), Map.of(
                byokId, totalsOf(UsageWindowKind.FIVE_HOURS, new UsageSum(new BigDecimal("2.5"), 300, 7)),
                platformId, totalsOf(UsageWindowKind.WEEK, new UsageSum(new BigDecimal("4"), 400, 2))));
        givenActiveWindows();

        List<LlmUsageResponse> result = service().usageForUser(USER_ID);

        assertEquals(2, result.size());
        verify(windowService, times(1)).states(USER_ID, NOW);

        LlmUsageResponse byokUsage = result.get(0);
        assertEquals(byokId, byokUsage.llmProviderId());
        assertEquals(AgentLlmResponse.Source.USER, byokUsage.source());
        LlmUsageResponse.WindowUsage fiveHours = window(byokUsage, UsageWindowKind.FIVE_HOURS);
        assertEquals(FIVE_OPENED, fiveHours.windowStart(), "начало окна — его якорь");
        assertEquals(FIVE_RESET, fiveHours.resetAt(), "момент сброса — якорь плюс длительность");
        assertEquals(0, fiveHours.points().compareTo(new BigDecimal("2.5")), fiveHours.points().toString());
        assertEquals(300L, fiveHours.tokens());
        assertEquals(7L, fiveHours.requests());
        assertEquals(1, fiveHours.quotas().size(), "у провайдера одна пятичасовая квота");
        assertEquals(100L, fiveHours.quotas().get(0).limitAmount());
        assertEquals(0, fiveHours.quotas().get(0).remaining().compareTo(new BigDecimal("97.5")));

        LlmUsageResponse.WindowUsage week = window(byokUsage, UsageWindowKind.WEEK);
        assertEquals(WEEK_OPENED, week.windowStart());
        assertEquals(WEEK_RESET, week.resetAt());
        assertTrue(week.quotas().isEmpty(), "недельной квоты у BYOK нет");

        LlmUsageResponse platformUsage = result.get(1);
        assertNull(platformUsage.llmProviderId(), "платформенный провайдер не адресуем");
        assertEquals(AgentLlmResponse.Source.PLATFORM, platformUsage.source());
        LlmUsageResponse.WindowUsage platformWeek = window(platformUsage, UsageWindowKind.WEEK);
        assertEquals(0, platformWeek.points().compareTo(new BigDecimal("4")));
        assertEquals(400L, platformWeek.tokens());
        assertEquals(2L, platformWeek.requests());
        assertEquals(1, platformWeek.quotas().size());
        assertEquals(0, platformWeek.quotas().get(0).remaining().compareTo(new BigDecimal("496")));
    }

    @Test
    @DisplayName("неактивные окна — ни начала, ни момента сброса")
    void inactiveWindowHasNoAnchorOrReset() {
        UUID byokId = UUID.randomUUID();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID))
                .thenReturn(List.of(provider(USER_ID, byokId, "my-openrouter")));
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of());
        when(quotaRepository.findAllByProviderIdIn(any())).thenReturn(List.of());
        stubTotals(List.of(byokId), Map.of(byokId, totalsOf(UsageWindowKind.FIVE_HOURS, zero())));
        when(windowService.states(USER_ID, NOW)).thenReturn(Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowState(null, null, false),
                UsageWindowKind.WEEK, new WindowState(null, null, false)));

        List<LlmUsageResponse> result = service().usageForUser(USER_ID);

        for (LlmUsageResponse.WindowUsage window : result.get(0).windows()) {
            assertNull(window.windowStart(), window.window().name());
            assertNull(window.resetAt(), window.window().name());
        }
    }

    @Test
    @DisplayName("вью отдаёт оба окна и считает каждое через UsageTotalsService")
    void everyWindowKindIsRead() {
        UUID byokId = UUID.randomUUID();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID))
                .thenReturn(List.of(provider(USER_ID, byokId, "my-openrouter")));
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of());
        when(quotaRepository.findAllByProviderIdIn(any())).thenReturn(List.of());
        stubTotals(List.of(byokId),
                Map.of(byokId, totalsOf(UsageWindowKind.FIVE_HOURS, new UsageSum(BigDecimal.ONE, 10, 1))));
        givenActiveWindows();

        List<LlmUsageResponse> result = service().usageForUser(USER_ID);

        assertEquals(List.of(UsageWindowKind.FIVE_HOURS, UsageWindowKind.WEEK),
                result.get(0).windows().stream().map(LlmUsageResponse.WindowUsage::window).toList());
        for (UsageWindowKind window : UsageWindowKind.values()) {
            verify(totalsService).totalsByProvider(USER_ID, List.of(byokId), window);
        }
        verify(windowService, times(1)).states(USER_ID, NOW);
        verifyNoMoreInteractions(totalsService);
    }

    @Test
    @DisplayName("несколько платформенных провайдеров — отдельный субъект, но один батч и одно состояние")
    void everyEnabledPlatformProviderIsItsOwnSubject() {
        LlmProvider first = provider(SystemSkillBootstrap.SYSTEM_USER_ID, UUID.randomUUID(), "platform");
        LlmProvider second = provider(SystemSkillBootstrap.SYSTEM_USER_ID, UUID.randomUUID(), "platform-images");
        LlmProvider disabled = LlmProvider.builder().id(UUID.randomUUID())
                .userId(SystemSkillBootstrap.SYSTEM_USER_ID).name("platform-off")
                .providerType(LlmProviderType.OPENAI_COMPATIBLE).enabled(false).build();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of());
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of(first, second, disabled));
        when(quotaRepository.findAllByProviderIdIn(any())).thenReturn(List.of());
        stubTotals(List.of(first.getId(), second.getId()), Map.of(
                first.getId(), totalsOf(UsageWindowKind.FIVE_HOURS, zero()),
                second.getId(), totalsOf(UsageWindowKind.FIVE_HOURS, zero())));
        givenActiveWindows();

        List<LlmUsageResponse> result = service().usageForUser(USER_ID);

        assertEquals(List.of("platform", "platform-images"),
                result.stream().map(LlmUsageResponse::providerName).toList());
        assertTrue(result.stream().allMatch(r -> r.llmProviderId() == null),
                "платформенный провайдер не адресуем");
        assertEquals(List.of(AgentLlmResponse.Source.PLATFORM, AgentLlmResponse.Source.PLATFORM),
                result.stream().map(LlmUsageResponse::source).toList());
        verify(windowService, times(1)).states(USER_ID, NOW);
        verify(totalsService, times(UsageWindowKind.values().length)).totalsByProvider(
                eq(USER_ID), eq(List.of(first.getId(), second.getId())), any());
        verifyNoMoreInteractions(totalsService);
    }

    @Test
    @DisplayName("снапшот для коннектора повторяет ту же вью, включая якорь и квоты")
    void snapshotMirrorsTheView() {
        UUID byokId = UUID.randomUUID();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID))
                .thenReturn(List.of(provider(USER_ID, byokId, "my-openrouter")));
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of());
        when(quotaRepository.findAllByProviderIdIn(any())).thenReturn(List.of(
                UsageQuota.builder().providerId(byokId)
                        .window(UsageWindowKind.FIVE_HOURS).limitAmount(10L).build()));
        stubTotals(List.of(byokId),
                Map.of(byokId, totalsOf(UsageWindowKind.FIVE_HOURS, new UsageSum(new BigDecimal("3"), 30, 3))));
        givenActiveWindows();

        var snapshot = service().usageForUserSnapshot(USER_ID);

        assertEquals(1, snapshot.size());
        var fiveHours = snapshot.get(0).windows().stream()
                .filter(w -> w.window() == UsageWindowKind.FIVE_HOURS).findFirst().orElseThrow();
        assertEquals(FIVE_OPENED, fiveHours.windowStart(), "снапшот отдаёт тот же якорь");
        assertEquals(0, fiveHours.points().compareTo(new BigDecimal("3")));
        assertEquals(30L, fiveHours.tokens());
        assertEquals(3L, fiveHours.requests());
        assertEquals(0, fiveHours.quotas().get(0).remaining().compareTo(new BigDecimal("7")));
    }
}
