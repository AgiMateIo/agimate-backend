package ru.agimate.controlapi.service.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.controller.manage.dto.llm.AgentLlmResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.LlmUsageResponse;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.LlmQuota;
import ru.agimate.controlapi.database.entities.LlmUsageCounter;
import ru.agimate.controlapi.database.enums.LlmProviderType;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;
import ru.agimate.controlapi.database.enums.UsageWindow;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.LlmQuotaRepository;
import ru.agimate.controlapi.database.repositories.LlmUsageCounterRepository;
import ru.agimate.controlapi.service.SystemSkillBootstrap;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("LlmUsageQueryService — вью расхода для фронта")
class LlmUsageQueryServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();

    @Mock
    private LlmProviderRepository llmProviderRepository;
    @Mock
    private LlmQuotaRepository quotaRepository;
    @Mock
    private LlmUsageCounterRepository counterRepository;

    @InjectMocks
    private LlmUsageQueryService service;

    @Test
    @DisplayName("BYOK — перспектива TOTAL с квотой; платформенный — USER без адресуемого id")
    void buildsBothPerspectives() {
        UUID byokId = UUID.randomUUID();
        LlmProvider byok = LlmProvider.builder()
                .id(byokId).userId(USER_ID).name("my-openrouter")
                .providerType(LlmProviderType.OPENAI_COMPATIBLE).enabled(true)
                .build();
        LlmProvider platform = LlmProvider.builder()
                .id(UUID.randomUUID()).userId(SystemSkillBootstrap.SYSTEM_USER_ID).name("platform")
                .providerType(LlmProviderType.OPENAI_COMPATIBLE).enabled(true)
                .build();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of(byok));
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of(platform));

        // Квоты и счётчики читаются одним запросом на всех провайдеров; платформенный субъект —
        // USER, поэтому его строка ищется по id пользователя, а не по TOTAL_SUBJECT_ID.
        when(quotaRepository.findAllByLlmProviderIdIn(anyCollection())).thenReturn(List.of(
                LlmQuota.builder().llmProviderId(byokId)
                        .subjectKind(UsageSubjectKind.TOTAL).window(SlidingWindow.DAY).limitAmount(1000L)
                        .build(),
                LlmQuota.builder().llmProviderId(platform.getId())
                        .subjectKind(UsageSubjectKind.USER).window(SlidingWindow.DAY).limitAmount(500L)
                        .build()));
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        when(counterRepository.findForSubjects(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of(
                        LlmUsageCounter.builder()
                                .llmProviderId(byokId)
                                .subjectKind(UsageSubjectKind.TOTAL)
                                .subjectId(LlmUsageCounter.TOTAL_SUBJECT_ID)
                                .window(UsageWindow.DAY)
                                .windowStart(today)
                                .tokens(300L).requests(7)
                                .build(),
                        LlmUsageCounter.builder()
                                .llmProviderId(platform.getId())
                                .subjectKind(UsageSubjectKind.USER)
                                .subjectId(USER_ID)
                                .window(UsageWindow.DAY)
                                .windowStart(today)
                                .tokens(100L).requests(2)
                                .build()));

        List<LlmUsageResponse> result = service.usageForUser(USER_ID);

        assertEquals(2, result.size());

        LlmUsageResponse byokUsage = result.get(0);
        assertEquals(byokId, byokUsage.llmProviderId());
        assertEquals(AgentLlmResponse.Source.USER, byokUsage.source());
        LlmUsageResponse.WindowUsage day = byokUsage.windows().stream()
                .filter(w -> w.window() == SlidingWindow.DAY).findFirst().orElseThrow();
        assertEquals(300L, day.usedTokens());
        assertEquals(7, day.requests());
        assertEquals(1000L, day.limitTokens());
        assertEquals(700L, day.remainingTokens());
        LlmUsageResponse.WindowUsage month = byokUsage.windows().stream()
                .filter(w -> w.window() == SlidingWindow.MONTH).findFirst().orElseThrow();
        assertEquals(0L, month.usedTokens());
        assertNull(month.limitTokens(), "квоты на месяц нет → лимит null");
        assertNull(month.remainingTokens());

        LlmUsageResponse platformUsage = result.get(1);
        assertNull(platformUsage.llmProviderId(), "платформенный провайдер не адресуем");
        assertEquals(AgentLlmResponse.Source.PLATFORM, platformUsage.source());
        LlmUsageResponse.WindowUsage platformDay = platformUsage.windows().stream()
                .filter(w -> w.window() == SlidingWindow.DAY).findFirst().orElseThrow();
        assertEquals(100L, platformDay.usedTokens(), "платформенный субъект — USER, не TOTAL");
        assertEquals(2, platformDay.requests());
        assertEquals(500L, platformDay.limitTokens());
        assertEquals(400L, platformDay.remainingTokens());
    }

    @Test
    @DisplayName("несколько платформенных провайдеров — отдельный субъект на каждый включённый")
    void everyEnabledPlatformProviderIsItsOwnSubject() {
        LlmProvider first = LlmProvider.builder()
                .id(UUID.randomUUID()).userId(SystemSkillBootstrap.SYSTEM_USER_ID).name("platform")
                .providerType(LlmProviderType.OPENAI_COMPATIBLE).enabled(true)
                .build();
        LlmProvider second = LlmProvider.builder()
                .id(UUID.randomUUID()).userId(SystemSkillBootstrap.SYSTEM_USER_ID).name("platform-images")
                .providerType(LlmProviderType.OPENAI_COMPATIBLE).enabled(true)
                .build();
        LlmProvider disabled = LlmProvider.builder()
                .id(UUID.randomUUID()).userId(SystemSkillBootstrap.SYSTEM_USER_ID).name("platform-off")
                .providerType(LlmProviderType.OPENAI_COMPATIBLE).enabled(false)
                .build();
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of());
        when(llmProviderRepository.findAllByUserIdOrderByCreatedAtDesc(
                SystemSkillBootstrap.SYSTEM_USER_ID)).thenReturn(List.of(first, second, disabled));
        when(quotaRepository.findAllByLlmProviderIdIn(anyCollection())).thenReturn(List.of());
        when(counterRepository.findForSubjects(anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(List.of());

        List<LlmUsageResponse> result = service.usageForUser(USER_ID);

        assertEquals(List.of("platform", "platform-images"),
                result.stream().map(LlmUsageResponse::providerName).toList());
        assertTrue(result.stream().allMatch(r -> r.llmProviderId() == null),
                "платформенный провайдер не адресуем");
        assertEquals(List.of(AgentLlmResponse.Source.PLATFORM, AgentLlmResponse.Source.PLATFORM),
                result.stream().map(LlmUsageResponse::source).toList());
    }
}
