package ru.agimate.controlapi.service.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.controller.manage.dto.llm.AgentLlmResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.LlmUsageResponse;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.LlmQuota;
import ru.agimate.controlapi.database.enums.LlmProviderType;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.LlmQuotaRepository;
import ru.agimate.controlapi.service.SystemSkillBootstrap;
import ru.agimate.controlapi.service.usage.UsageTotalsService;
import ru.agimate.controlapi.service.usage.UsageTotalsService.UsageSum;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("LlmUsageQueryService — вью расхода поверх UsageTotalsService")
class LlmUsageQueryServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 10, 30);

    @Mock
    private LlmProviderRepository llmProviderRepository;
    @Mock
    private LlmQuotaRepository quotaRepository;
    @Mock
    private UsageTotalsService totalsService;

    private LlmUsageQueryService service() {
        return new LlmUsageQueryService(llmProviderRepository, quotaRepository, totalsService,
                Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    private static UsageSum zero() {
        return new UsageSum(BigDecimal.ZERO, 0, 0);
    }

    /** One provider's totals by window with the given non-zero window. */
    private static Map<SlidingWindow, UsageSum> totalsOf(SlidingWindow window, UsageSum sum) {
        Map<SlidingWindow, UsageSum> byWindow = new EnumMap<>(SlidingWindow.class);
        for (SlidingWindow w : SlidingWindow.values()) {
            byWindow.put(w, zero());
        }
        byWindow.put(window, sum);
        return byWindow;
    }

    /**
     * Stubs the batched reads: one call per window, carrying every subject's provider id. Any other
     * shape of the call (per-subject, or a different id list) stays unstubbed and fails the test.
     */
    private void stubTotals(List<UUID> providerIds, Map<UUID, Map<SlidingWindow, UsageSum>> byProvider) {
        for (SlidingWindow window : SlidingWindow.values()) {
            Map<UUID, UsageSum> byWindow = new HashMap<>();
            for (UUID id : providerIds) {
                byWindow.put(id, byProvider.get(id).get(window));
            }
            when(totalsService.totalsByProvider(USER_ID, providerIds, window)).thenReturn(byWindow);
        }
    }

    private static LlmProvider provider(UUID userId, UUID id, String name) {
        return LlmProvider.builder().id(id).userId(userId).name(name)
                .providerType(LlmProviderType.OPENAI_COMPATIBLE).enabled(true).build();
    }

    private static LlmUsageResponse.WindowUsage window(LlmUsageResponse usage, SlidingWindow kind) {
        return usage.windows().stream().filter(w -> w.window() == kind).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("BYOK — перспектива USER с точками, токенами и запросами; платформенный не адресуем")
    void buildsBothPerspectives() {
        UUID byokId = UUID.randomUUID();
        UUID platformId = UUID.randomUUID();
        LlmProvider byok = provider(USER_ID, byokId, "my-openrouter");
        LlmProvider platform = provider(SystemSkillBootstrap.SYSTEM_USER_ID, platformId, "platform");
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of(byok));
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of(platform));
        when(quotaRepository.findAllByLlmProviderIdIn(any())).thenReturn(List.of(
                LlmQuota.builder().llmProviderId(byokId).subjectKind(UsageSubjectKind.TOTAL)
                        .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(100L).build(),
                LlmQuota.builder().llmProviderId(byokId).subjectKind(UsageSubjectKind.TOTAL)
                        .window(SlidingWindow.DAY).metric(QuotaMetric.TOKENS).limitAmount(1000L).build(),
                LlmQuota.builder().llmProviderId(byokId).subjectKind(UsageSubjectKind.AGENT)
                        .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(1L).build(),
                LlmQuota.builder().llmProviderId(platformId).subjectKind(UsageSubjectKind.USER)
                        .window(SlidingWindow.MONTH).metric(QuotaMetric.TOKENS).limitAmount(500L).build()));
        stubTotals(List.of(byokId, platformId), Map.of(
                byokId, totalsOf(SlidingWindow.DAY, new UsageSum(new BigDecimal("2.5"), 300, 7)),
                platformId, totalsOf(SlidingWindow.MONTH, new UsageSum(new BigDecimal("4"), 400, 2))));

        List<LlmUsageResponse> result = service().usageForUser(USER_ID);

        assertEquals(2, result.size());

        LlmUsageResponse byokUsage = result.get(0);
        assertEquals(byokId, byokUsage.llmProviderId());
        assertEquals(AgentLlmResponse.Source.USER, byokUsage.source());
        LlmUsageResponse.WindowUsage day = window(byokUsage, SlidingWindow.DAY);
        assertEquals(LocalDateTime.of(2026, 12, 4, 10, 30), day.windowStart(),
                "начало окна — WindowBounds от текущего момента");
        assertEquals(0, day.points().compareTo(new BigDecimal("2.5")), day.points().toString());
        assertEquals(300L, day.tokens());
        assertEquals(7L, day.requests());
        assertEquals(2, day.quotas().size(), "AGENT-строка не показывается");
        Map<QuotaMetric, LlmUsageResponse.QuotaUsage> quotas = day.quotas().stream()
                .collect(Collectors.toMap(LlmUsageResponse.QuotaUsage::metric, q -> q));
        assertEquals(100L, quotas.get(QuotaMetric.POINTS).limitAmount());
        assertEquals(0, quotas.get(QuotaMetric.POINTS).remaining().compareTo(new BigDecimal("97.5")));
        assertEquals(1000L, quotas.get(QuotaMetric.TOKENS).limitAmount());
        assertEquals(0, quotas.get(QuotaMetric.TOKENS).remaining().compareTo(new BigDecimal("700")));

        LlmUsageResponse.WindowUsage month = window(byokUsage, SlidingWindow.MONTH);
        assertEquals(LocalDateTime.of(2026, 11, 5, 10, 30), month.windowStart());
        assertTrue(month.quotas().isEmpty(), "месячной квоты у BYOK нет");

        LlmUsageResponse platformUsage = result.get(1);
        assertNull(platformUsage.llmProviderId(), "платформенный провайдер не адресуем");
        assertEquals(AgentLlmResponse.Source.PLATFORM, platformUsage.source());
        LlmUsageResponse.WindowUsage platformMonth = window(platformUsage, SlidingWindow.MONTH);
        assertEquals(0, platformMonth.points().compareTo(new BigDecimal("4")));
        assertEquals(400L, platformMonth.tokens());
        assertEquals(2L, platformMonth.requests());
        assertEquals(1, platformMonth.quotas().size());
        assertEquals(0, platformMonth.quotas().get(0).remaining().compareTo(new BigDecimal("100")));
    }

    @Test
    @DisplayName("вью отдаёт все четыре скользящих окна и считает каждое через UsageTotalsService")
    void everySlidingWindowIsRead() {
        UUID byokId = UUID.randomUUID();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID))
                .thenReturn(List.of(provider(USER_ID, byokId, "my-openrouter")));
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of());
        when(quotaRepository.findAllByLlmProviderIdIn(any())).thenReturn(List.of());
        stubTotals(List.of(byokId),
                Map.of(byokId, totalsOf(SlidingWindow.DAY, new UsageSum(BigDecimal.ONE, 10, 1))));

        List<LlmUsageResponse> result = service().usageForUser(USER_ID);

        assertEquals(List.of(SlidingWindow.THREE_HOURS, SlidingWindow.DAY,
                        SlidingWindow.WEEK, SlidingWindow.MONTH),
                result.get(0).windows().stream().map(LlmUsageResponse.WindowUsage::window).toList());
        for (SlidingWindow window : SlidingWindow.values()) {
            verify(totalsService).totalsByProvider(USER_ID, List.of(byokId), window);
        }
        verifyNoMoreInteractions(totalsService);
    }

    @Test
    @DisplayName("несколько платформенных провайдеров — отдельный субъект, но один батч на окно")
    void everyEnabledPlatformProviderIsItsOwnSubject() {
        LlmProvider first = provider(SystemSkillBootstrap.SYSTEM_USER_ID, UUID.randomUUID(), "platform");
        LlmProvider second = provider(SystemSkillBootstrap.SYSTEM_USER_ID, UUID.randomUUID(), "platform-images");
        LlmProvider disabled = LlmProvider.builder().id(UUID.randomUUID())
                .userId(SystemSkillBootstrap.SYSTEM_USER_ID).name("platform-off")
                .providerType(LlmProviderType.OPENAI_COMPATIBLE).enabled(false).build();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of());
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of(first, second, disabled));
        when(quotaRepository.findAllByLlmProviderIdIn(any())).thenReturn(List.of());
        stubTotals(List.of(first.getId(), second.getId()), Map.of(
                first.getId(), totalsOf(SlidingWindow.DAY, zero()),
                second.getId(), totalsOf(SlidingWindow.DAY, zero())));

        List<LlmUsageResponse> result = service().usageForUser(USER_ID);

        assertEquals(List.of("platform", "platform-images"),
                result.stream().map(LlmUsageResponse::providerName).toList());
        assertTrue(result.stream().allMatch(r -> r.llmProviderId() == null),
                "платформенный провайдер не адресуем");
        assertEquals(List.of(AgentLlmResponse.Source.PLATFORM, AgentLlmResponse.Source.PLATFORM),
                result.stream().map(LlmUsageResponse::source).toList());
        verify(totalsService, times(SlidingWindow.values().length)).totalsByProvider(
                eq(USER_ID), eq(List.of(first.getId(), second.getId())), any());
        verifyNoMoreInteractions(totalsService);
    }

    @Test
    @DisplayName("снапшот для коннектора повторяет ту же вью, включая точки и квоты")
    void snapshotMirrorsTheView() {
        UUID byokId = UUID.randomUUID();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID))
                .thenReturn(List.of(provider(USER_ID, byokId, "my-openrouter")));
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of());
        when(quotaRepository.findAllByLlmProviderIdIn(any())).thenReturn(List.of(
                LlmQuota.builder().llmProviderId(byokId).subjectKind(UsageSubjectKind.TOTAL)
                        .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(10L).build()));
        stubTotals(List.of(byokId),
                Map.of(byokId, totalsOf(SlidingWindow.DAY, new UsageSum(new BigDecimal("3"), 30, 3))));

        var snapshot = service().usageForUserSnapshot(USER_ID);

        assertEquals(1, snapshot.size());
        var day = snapshot.get(0).windows().stream()
                .filter(w -> w.window() == SlidingWindow.DAY).findFirst().orElseThrow();
        assertEquals(0, day.points().compareTo(new BigDecimal("3")));
        assertEquals(30L, day.tokens());
        assertEquals(3L, day.requests());
        assertEquals(QuotaMetric.POINTS, day.quotas().get(0).metric());
        assertEquals(0, day.quotas().get(0).remaining().compareTo(new BigDecimal("7")));
    }

    @Test
    @DisplayName("LLM-строка назначения не привязана к провайдеру и в провайдерской вью не показывается")
    void purposeQuotasAreNotProviderQuotas() {
        UUID byokId = UUID.randomUUID();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID))
                .thenReturn(List.of(provider(USER_ID, byokId, "my-openrouter")));
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of());
        when(quotaRepository.findAllByLlmProviderIdIn(anyList())).thenReturn(List.of(
                LlmQuota.builder().resource(UsageResource.LLM)
                        .modelPurpose(LlmPurpose.CHAT.name()).window(SlidingWindow.DAY)
                        .metric(QuotaMetric.POINTS).limitAmount(10L).build()));
        stubTotals(List.of(byokId), Map.of(byokId, totalsOf(SlidingWindow.DAY, zero())));

        List<LlmUsageResponse> result = service().usageForUser(USER_ID);

        assertTrue(result.get(0).windows().stream().allMatch(w -> w.quotas().isEmpty()));
    }
}
