package ru.agimate.controlapi.service.llm;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.AgentLlm;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.LlmProviderModel;
import ru.agimate.controlapi.database.entities.PlatformLlm;
import ru.agimate.controlapi.database.enums.LlmProviderModelStatus;
import ru.agimate.controlapi.database.enums.LlmProviderType;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.LlmSource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.projections.AgentLlmAccess;
import ru.agimate.controlapi.database.projections.LlmModelRow;
import ru.agimate.controlapi.database.repositories.AgentLlmRepository;
import ru.agimate.controlapi.database.repositories.AgentRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderModelRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.PlatformLlmRepository;
import ru.agimate.controlapi.service.LlmProviderService;
import ru.agimate.controlapi.service.SystemSkillBootstrap;
import ru.agimate.controlapi.service.llm.LlmCredentialsResolver.ResolvedLlm;
import ru.agimate.controlapi.service.usage.plan.PlanQuotaEnforcer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("LlmCredentialsResolver.resolveFor — первая пригодная привязка цепочки")
class LlmCredentialsResolverTest {

    private final UUID agentId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();

    @Mock
    private AgentRepository agentRepository;
    @Mock
    private AgentLlmRepository agentLlmRepository;
    @Mock
    private PlatformLlmRepository platformLlmRepository;
    @Mock
    private LlmProviderRepository llmProviderRepository;
    @Mock
    private LlmProviderModelRepository llmProviderModelRepository;
    @Mock
    private LlmProviderService llmProviderService;
    @Mock
    private PlanQuotaEnforcer planEnforcer;
    @InjectMocks
    private LlmCredentialsResolver resolver;

    /** The agent under test; a test switches the source before calling the resolver. */
    private LlmSource agentSource = LlmSource.BYOK;

    /** Привязки, которые отдаст единственный запрос всех привязок агента. */
    private final List<AgentLlm> allBindings = new ArrayList<>();

    @BeforeEach
    void stubAgent() {
        // lenient: the static registryDefaults tests never call resolveFor
        lenient().when(agentRepository.findAccessById(agentId))
                .thenAnswer(inv -> Optional.of(new AgentLlmAccess(userId, agentSource)));
    }

    private void platformAgent() {
        agentSource = LlmSource.PLATFORM;
    }

    // ---- helpers ---------------------------------------------------------------------------

    private LlmProvider provider(String name) {
        return LlmProvider.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .name(name)
                .providerType(LlmProviderType.OPENAI_COMPATIBLE)
                .baseUrl("https://openrouter.ai/api/v1")
                .enabled(true)
                .build();
    }

    private LlmProvider platformProvider() {
        return platformProvider("platform");
    }

    private LlmProvider platformProvider(String name) {
        LlmProvider platform = provider(name);
        platform.setUserId(SystemSkillBootstrap.SYSTEM_USER_ID);
        return platform;
    }

    private static LlmModelRow row(LlmProvider provider, String model, List<String> in,
                                   List<String> out, LlmProviderModelStatus status) {
        return new LlmModelRow(provider.getId(), model, status, in, out, null, null, null, null);
    }

    private static LlmModelRow alive(LlmProvider provider, String name, List<String> in,
                                     List<String> out) {
        return row(provider, name, in, out, LlmProviderModelStatus.AVAILABLE);
    }

    private static LlmModelRow textModel(LlmProvider provider, String name) {
        return alive(provider, name, List.of("text"), List.of("text"));
    }

    private static AgentLlm binding(LlmProvider provider, String model, LlmPurpose purpose, int priority) {
        return AgentLlm.builder()
                .agentId(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .llmProviderId(provider.getId())
                .model(model)
                .purpose(purpose)
                .priority(priority)
                .build();
    }

    private static PlatformLlm platformBinding(LlmProvider provider, String model, LlmPurpose purpose,
                                               int priority) {
        return PlatformLlm.builder()
                .llmProviderId(provider.getId())
                .model(model)
                .purpose(purpose)
                .priority(priority)
                .build();
    }

    /** Adds the bindings to the single all-purposes read; order inside a purpose is by priority. */
    private void stubChain(LlmPurpose purpose, AgentLlm... bindings) {
        allBindings.addAll(List.of(bindings));
        when(agentLlmRepository.findAllByAgentIdOrderByPurposeAscPriorityAsc(agentId))
                .thenAnswer(inv -> allBindings.stream()
                        .sorted(Comparator.comparingInt(AgentLlm::getPriority))
                        .toList());
    }

    /** The platform purpose's rows, already in priority order. */
    private void stubPlatformChain(LlmPurpose purpose, PlatformLlm... bindings) {
        when(platformLlmRepository.findAllByPurposeOrderByPriorityAsc(purpose))
                .thenReturn(List.of(bindings));
    }

    private void stubNoPlatformChain(LlmPurpose purpose) {
        when(platformLlmRepository.findAllByPurposeOrderByPriorityAsc(purpose))
                .thenReturn(List.of());
    }

    /** Providers of a chain are read in one query by id. */
    private void stubProviders(LlmProvider... providers) {
        when(llmProviderRepository.findAllByIdIn(
                Arrays.stream(providers).map(LlmProvider::getId).toList()))
                .thenReturn(List.of(providers));
    }

    /** The single batch registry read returns these narrow rows, for any requested pairs. */
    private void stubRows(LlmModelRow... rows) {
        when(llmProviderModelRepository.findRowsForCandidates(anyCollection(), anyCollection()))
                .thenReturn(List.of(rows));
    }

    private void stubRawMetadata(LlmProvider provider, String model, Map<String, Object> raw) {
        when(llmProviderModelRepository.findByLlmProviderIdAndModel(provider.getId(), model))
                .thenReturn(Optional.of(LlmProviderModel.builder()
                        .llmProviderId(provider.getId())
                        .model(model)
                        .rawMetadata(raw)
                        .build()));
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Collection<UUID>> providerIdCaptor() {
        return ArgumentCaptor.forClass(Collection.class);
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Collection<String>> modelCaptor() {
        return ArgumentCaptor.forClass(Collection.class);
    }

    // ---- CHAT ------------------------------------------------------------------------------

    @Nested
    @DisplayName("CHAT — явная цепочка привязок BYOK")
    class ChatChain {

        @Test
        @DisplayName("берётся первая по priority привязка, платформа не опрашивается")
        void firstByPriority() {
            LlmProvider first = provider("first");
            LlmProvider second = provider("second");
            stubChain(LlmPurpose.CHAT,
                    binding(first, "primary", LlmPurpose.CHAT, 0),
                    binding(second, "backup", LlmPurpose.CHAT, 1));
            stubProviders(first, second);
            stubRows();
            when(llmProviderService.decryptApiKey(first)).thenReturn("sk-first");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.CHAT);

            assertEquals("primary", resolved.model());
            assertEquals("sk-first", resolved.apiKey());
            assertFalse(resolved.platformFallback());
            verify(planEnforcer, never()).checkLlm(any(), any());
            verifyNoInteractions(platformLlmRepository);
        }

        @Test
        @DisplayName("агент на своих ключах план не проверяет")
        void byokAgentNeverChecksThePlan() {
            LlmProvider p = provider("mine");
            stubChain(LlmPurpose.CHAT, binding(p, "m", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows();
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk");

            resolver.resolveFor(agentId, userId, LlmPurpose.CHAT);

            verify(planEnforcer, never()).checkLlm(any(), any());
        }

        @Test
        @DisplayName("выключенный провайдер пропускается — вызов переходит на следующую привязку")
        void skipsDisabledProvider() {
            LlmProvider disabled = provider("off");
            disabled.setEnabled(false);
            LlmProvider alive = provider("on");
            stubChain(LlmPurpose.CHAT,
                    binding(disabled, "dead", LlmPurpose.CHAT, 0),
                    binding(alive, "alive", LlmPurpose.CHAT, 1));
            stubProviders(disabled, alive);
            stubRows();
            when(llmProviderService.decryptApiKey(alive)).thenReturn("sk-alive");

            assertEquals("alive", resolver.resolveFor(agentId, userId, LlmPurpose.CHAT).model());

        }

        @Test
        @DisplayName("модель, выпавшая из листинга, пропускается")
        void skipsUnavailableModel() {
            LlmProvider p = provider("p");
            stubChain(LlmPurpose.CHAT,
                    binding(p, "gone", LlmPurpose.CHAT, 0),
                    binding(p, "alive", LlmPurpose.CHAT, 1));
            stubProviders(p);
            stubRows(row(p, "gone", List.of("text"), List.of("text"),
                            LlmProviderModelStatus.UNAVAILABLE),
                    textModel(p, "alive"));
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk");

            assertEquals("alive", resolver.resolveFor(agentId, userId, LlmPurpose.CHAT).model());
        }

        @Test
        @DisplayName("все кандидаты выключены → LlmProviderDisabledException")
        void allDisabled() {
            LlmProvider one = provider("one");
            one.setEnabled(false);
            LlmProvider two = provider("two");
            two.setEnabled(false);
            stubChain(LlmPurpose.CHAT,
                    binding(one, "m1", LlmPurpose.CHAT, 0),
                    binding(two, "m2", LlmPurpose.CHAT, 1));
            stubProviders(one, two);

            assertThrows(LlmProviderDisabledException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.CHAT));
            verify(llmProviderService, never()).decryptApiKey(any());
            verifyNoInteractions(llmProviderModelRepository);
        }

        @Test
        @DisplayName("непригодны все по прочим причинам → NotFoundStatusException (в ран уедет NOT_FOUND)")
        void nothingEligibleIsNotFound() {
            LlmProvider p = provider("p");
            stubChain(LlmPurpose.CHAT, binding(p, "gone", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows(row(p, "gone", List.of("text"), List.of("text"),
                    LlmProviderModelStatus.UNAVAILABLE));

            NotFoundStatusException e = assertThrows(NotFoundStatusException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.CHAT));

            assertTrue(e.getMessage().contains("gone"), e.getMessage());
            verifyNoInteractions(platformLlmRepository);
        }

        @Test
        @DisplayName("явные привязки закрыты: платформа не подставляется даже когда все непригодны")
        void explicitChainNeverReachesPlatform() {
            LlmProvider disabled = provider("off");
            disabled.setEnabled(false);
            stubChain(LlmPurpose.CHAT, binding(disabled, "dead", LlmPurpose.CHAT, 0));
            stubProviders(disabled);

            assertThrows(LlmProviderDisabledException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.CHAT));
            verifyNoInteractions(platformLlmRepository);
        }

        @Test
        @DisplayName("BYOK без CHAT — штатный отказ, платформа не подставляется")
        void byokWithoutChatIsNotFound() {
            NotFoundStatusException e = assertThrows(NotFoundStatusException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.CHAT));

            assertTrue(e.getMessage().contains("BYOK"), e.getMessage());
            verifyNoInteractions(platformLlmRepository);
            verifyNoInteractions(llmProviderRepository);
            verifyNoInteractions(llmProviderModelRepository);
        }

        @Test
        @DisplayName("смена модели между вызовами: выпавшая привязка уступает следующей")
        void picksNextBindingOnTheSecondCall() {
            LlmProvider p = provider("p");
            stubChain(LlmPurpose.CHAT,
                    binding(p, "first", LlmPurpose.CHAT, 0),
                    binding(p, "second", LlmPurpose.CHAT, 1));
            stubProviders(p);
            when(llmProviderModelRepository.findRowsForCandidates(anyCollection(), anyCollection()))
                    .thenReturn(List.of(textModel(p, "first"), textModel(p, "second")),
                            List.of(row(p, "first", List.of("text"), List.of("text"),
                                            LlmProviderModelStatus.UNAVAILABLE),
                                    textModel(p, "second")));
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk");

            assertEquals("first", resolver.resolveFor(agentId, userId, LlmPurpose.CHAT).model());

            // реестр обновился между вызовами — резолвер ничего не кеширует
            assertEquals("second", resolver.resolveFor(agentId, userId, LlmPurpose.CHAT).model());
        }
    }

    @Nested
    @DisplayName("CHAT — платформенная цепочка PLATFORM-агента")
    class ChatPlatform {

        @Test
        @DisplayName("модель берётся из platform_llms[CHAT], привязки агента не читаются")
        void takesFirstChatModelOfPlatform() {
            platformAgent();
            LlmProvider platform = platformProvider();
            stubPlatformChain(LlmPurpose.CHAT, platformBinding(platform, "free-model", LlmPurpose.CHAT, 0));
            stubProviders(platform);
            stubRows();
            when(llmProviderService.decryptApiKey(platform)).thenReturn("sk-platform");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.CHAT);

            assertEquals("free-model", resolved.model());
            assertTrue(resolved.platformFallback());
            verifyNoInteractions(agentLlmRepository);
        }

        @Test
        @DisplayName("выпавшая модель платформенной цепочки пропускается — берётся следующая")
        void skipsUnavailablePlatformModel() {
            platformAgent();
            LlmProvider platform = platformProvider();
            stubPlatformChain(LlmPurpose.CHAT,
                    platformBinding(platform, "gone", LlmPurpose.CHAT, 0),
                    platformBinding(platform, "alive", LlmPurpose.CHAT, 1));
            stubProviders(platform);
            stubRows(row(platform, "gone", List.of("text"), List.of("text"),
                            LlmProviderModelStatus.UNAVAILABLE),
                    textModel(platform, "alive"));
            when(llmProviderService.decryptApiKey(platform)).thenReturn("sk-platform");

            assertEquals("alive", resolver.resolveFor(agentId, userId, LlmPurpose.CHAT).model());
        }

        @Test
        @DisplayName("пустая платформенная цепочка CHAT → 404 с указанием, чего не хватает")
        void platformWithoutChatChain() {
            platformAgent();
            stubNoPlatformChain(LlmPurpose.CHAT);

            NotFoundStatusException e = assertThrows(NotFoundStatusException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.CHAT));
            assertTrue(e.getMessage().contains("declares no CHAT models"), e.getMessage());
            verifyNoInteractions(llmProviderRepository);
            verifyNoInteractions(llmProviderModelRepository);
        }

        @Test
        @DisplayName("выключенный платформенный провайдер остаётся кандидатом → FAILED_PRECONDITION")
        void disabledPlatformProviderIsNotSilentlyDropped() {
            platformAgent();
            LlmProvider platform = platformProvider();
            platform.setEnabled(false);
            stubPlatformChain(LlmPurpose.CHAT, platformBinding(platform, "m", LlmPurpose.CHAT, 0));
            stubProviders(platform);

            assertThrows(LlmProviderDisabledException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.CHAT));
            verifyNoInteractions(llmProviderModelRepository);
        }

        @Test
        @DisplayName("план проверяется один раз до цепочки")
        void planCheckedOnceProviderQuotaPerCandidate() {
            platformAgent();
            LlmProvider platform = platformProvider();
            stubPlatformChain(LlmPurpose.CHAT,
                    platformBinding(platform, "gone", LlmPurpose.CHAT, 0),
                    platformBinding(platform, "alive", LlmPurpose.CHAT, 1));
            stubProviders(platform);
            stubRows(row(platform, "gone", List.of("text"), List.of("text"),
                            LlmProviderModelStatus.UNAVAILABLE),
                    textModel(platform, "alive"));
            when(llmProviderService.decryptApiKey(platform)).thenReturn("sk-platform");

            assertEquals("alive", resolver.resolveFor(agentId, userId, LlmPurpose.CHAT).model());

            verify(planEnforcer, times(1)).checkLlm(userId, LlmPurpose.CHAT);
        }

        @Test
        @DisplayName("исчерпанный план — отказ всему вызову, к следующему провайдеру не переходит")
        void exhaustedPlanFailsTheWholeCall() {
            platformAgent();
            doThrow(new QuotaExceededException("Лимит плана исчерпан", UsageWindowKind.WEEK))
                    .when(planEnforcer).checkLlm(userId, LlmPurpose.CHAT);

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.CHAT));

            assertEquals(UsageWindowKind.WEEK, e.getWindow());
            verifyNoInteractions(platformLlmRepository);
            verifyNoInteractions(llmProviderModelRepository);
            verify(llmProviderService, never()).decryptApiKey(any());
        }

        @Test
        @DisplayName("перегрузка без userId берёт владельца агента для проверки плана")
        void twoArgOverloadUsesAgentOwner() {
            LlmProvider platform = platformProvider();
            when(agentRepository.findAccessById(agentId))
                    .thenReturn(Optional.of(new AgentLlmAccess(userId, LlmSource.PLATFORM)));
            stubPlatformChain(LlmPurpose.CHAT, platformBinding(platform, "free-model", LlmPurpose.CHAT, 0));
            stubProviders(platform);
            stubRows();
            when(llmProviderService.decryptApiKey(platform)).thenReturn("sk-platform");

            ResolvedLlm resolved = resolver.resolveFor(agentId, LlmPurpose.CHAT);

            assertEquals("free-model", resolved.model());
            assertTrue(resolved.platformFallback());
            verify(planEnforcer).checkLlm(userId, LlmPurpose.CHAT);
            verify(agentRepository, times(1)).findAccessById(agentId);
            verify(agentRepository, never()).findById(any());
        }

        @Test
        @DisplayName("трёхаргументная перегрузка проверяет план по переданному userId")
        void threeArgOverloadKeepsPassedUserId() {
            UUID callerUserId = UUID.randomUUID();
            LlmProvider platform = platformProvider();
            when(agentRepository.findAccessById(agentId))
                    .thenReturn(Optional.of(new AgentLlmAccess(userId, LlmSource.PLATFORM)));
            stubPlatformChain(LlmPurpose.CHAT, platformBinding(platform, "free-model", LlmPurpose.CHAT, 0));
            stubProviders(platform);
            stubRows();
            when(llmProviderService.decryptApiKey(platform)).thenReturn("sk-platform");

            resolver.resolveFor(agentId, callerUserId, LlmPurpose.CHAT);

            verify(planEnforcer).checkLlm(callerUserId, LlmPurpose.CHAT);
            verify(agentRepository, never()).findById(any());
        }

        @Test
        @DisplayName("неизвестный агент → NotFoundStatusException")
        void unknownAgentIsNotFound() {
            when(agentRepository.findAccessById(agentId)).thenReturn(Optional.empty());

            NotFoundStatusException e = assertThrows(NotFoundStatusException.class,
                    () -> resolver.resolveFor(agentId, LlmPurpose.CHAT));
            assertEquals("Agent not found: " + agentId, e.getMessage());
        }
    }

    // ---- ROUTINE ---------------------------------------------------------------------------

    @Nested
    @DisplayName("ROUTINE — рутина платформы")
    class Routine {

        @Test
        @DisplayName("явная ROUTINE-цепочка побеждает и на платформу не уходит")
        void explicitRoutineChainWins() {
            LlmProvider p = provider("mine");
            stubChain(LlmPurpose.ROUTINE, binding(p, "cheap", LlmPurpose.ROUTINE, 0));
            stubProviders(p);
            stubRows();
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk");

            assertEquals("cheap", resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE).model());
            verifyNoInteractions(platformLlmRepository);
        }

        @Test
        @DisplayName("ROUTINE-список провайдера, через которого агент уже говорит")
        void fromChatProviderList() {
            LlmProvider p = provider("my-openrouter");
            p.setPurposePriority(Map.of(LlmPurpose.ROUTINE, List.of("cheap-model")));
            stubChain(LlmPurpose.CHAT, binding(p, "chat-model", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows();
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE);

            assertEquals("cheap-model", resolved.model());
            assertFalse(resolved.platformFallback());
            verifyNoInteractions(platformLlmRepository);
        }

        @Test
        @DisplayName("списка ROUTINE нет — берётся модель CHAT агента")
        void fallsBackToChatModel() {
            LlmProvider p = provider("my-deepseek");
            p.setPurposePriority(Map.of(LlmPurpose.CHAT, List.of("chat-model")));
            stubChain(LlmPurpose.CHAT, binding(p, "chat-model", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows();
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE);

            assertEquals("chat-model", resolved.model());
            assertEquals(p, resolved.provider());
        }

        @Test
        @DisplayName("пустой ROUTINE-список не мешает фолбэку на CHAT")
        void emptyRoutineListStillFallsBackToChat() {
            LlmProvider p = provider("my-deepseek");
            p.setPurposePriority(Map.of(
                    LlmPurpose.ROUTINE, List.of(),
                    LlmPurpose.CHAT, List.of("chat-model")));
            stubChain(LlmPurpose.CHAT, binding(p, "chat-model", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows();
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            assertEquals("chat-model", resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE).model());
        }

        @Test
        @DisplayName("за BYOK-агентом платформа не подставляется")
        void platformNotSubstitutedBehindByok() {
            LlmProvider p = provider("my-deepseek");
            p.setPurposePriority(Map.of(LlmPurpose.CHAT, List.of("retired-chat")));
            stubChain(LlmPurpose.CHAT, binding(p, "retired-chat", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows(row(p, "retired-chat", List.of("text"), List.of("text"),
                    LlmProviderModelStatus.UNAVAILABLE));

            assertThrows(NotFoundStatusException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE));
            verifyNoInteractions(platformLlmRepository);
        }

        @Test
        @DisplayName("PLATFORM-агент: цепочка platform_llms[ROUTINE]")
        void platformRoutineChain() {
            platformAgent();
            LlmProvider platform = platformProvider();
            stubPlatformChain(LlmPurpose.ROUTINE,
                    platformBinding(platform, "cheap-model", LlmPurpose.ROUTINE, 0));
            stubNoPlatformChain(LlmPurpose.CHAT);
            stubProviders(platform);
            stubRows();
            when(llmProviderService.decryptApiKey(platform)).thenReturn("sk-platform");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE);

            assertEquals("cheap-model", resolved.model());
            assertTrue(resolved.platformFallback());
            verifyNoInteractions(agentLlmRepository);
        }

        @Test
        @DisplayName("PLATFORM-агент без ROUTINE-цепочки — platform_llms[CHAT]")
        void platformRoutineFallsBackToChatChain() {
            agentSource = LlmSource.PLATFORM;
            LlmProvider platform = platformProvider();
            stubNoPlatformChain(LlmPurpose.ROUTINE);
            stubPlatformChain(LlmPurpose.CHAT,
                    platformBinding(platform, "chat-model", LlmPurpose.CHAT, 0));
            stubProviders(platform);
            stubRows();
            when(llmProviderService.decryptApiKey(platform)).thenReturn("sk-platform");

            assertEquals("chat-model", resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE).model());
        }

        @Test
        @DisplayName("одни выборки на ROUTINE: привязки, провайдеры и строки реестра — без повторов")
        void byokRoutineReadsEachTableOnce() {
            LlmProvider p = provider("my-openrouter");
            p.setPurposePriority(Map.of(LlmPurpose.ROUTINE, List.of("cheap", "second")));
            stubChain(LlmPurpose.CHAT, binding(p, "chat-model", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows();
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE);

            assertEquals("cheap", resolved.model());
            verify(agentLlmRepository, times(1)).findAllByAgentIdOrderByPurposeAscPriorityAsc(agentId);
            verify(agentLlmRepository, never())
                    .findAllByAgentIdAndPurposeOrderByPriorityAsc(any(), any());
            verify(llmProviderRepository, times(1)).findAllByIdIn(List.of(p.getId()));
            ArgumentCaptor<Collection<String>> modelsCaptor = modelCaptor();
            verify(llmProviderModelRepository, times(1))
                    .findRowsForCandidates(anyCollection(), modelsCaptor.capture());
            assertEquals(Set.of("cheap", "second", "chat-model"),
                    Set.copyOf(modelsCaptor.getValue()));
            verify(llmProviderModelRepository, never()).findAllByLlmProviderIdOrderByModel(any());
        }
    }

    // ---- медиа -----------------------------------------------------------------------------

    @Nested
    @DisplayName("IMAGE/VISION — модель с нужной модальностью")
    class Media {

        @Test
        @DisplayName("явная цепочка: модель без image в output_modalities пропускается")
        void skipsModelWithoutImageOutput() {
            LlmProvider p = provider("mine");
            stubChain(LlmPurpose.IMAGE,
                    binding(p, "text-only", LlmPurpose.IMAGE, 0),
                    binding(p, "painter", LlmPurpose.IMAGE, 1));
            stubProviders(p);
            stubRows(textModel(p, "text-only"),
                    alive(p, "painter", List.of("text"), List.of("image")));
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            assertEquals("painter", resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE).model());
        }

        @Test
        @DisplayName("VISION требует image во входных модальностях")
        void visionRequiresImageInput() {
            LlmProvider p = provider("mine");
            stubChain(LlmPurpose.VISION,
                    binding(p, "text-only", LlmPurpose.VISION, 0),
                    binding(p, "sees", LlmPurpose.VISION, 1));
            stubProviders(p);
            stubRows(textModel(p, "text-only"),
                    alive(p, "sees", List.of("text", "image"), List.of("text")));
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            assertEquals("sees", resolver.resolveFor(agentId, userId, LlmPurpose.VISION).model());
        }

        @Test
        @DisplayName("модели нет в реестре вовсе → берётся как есть: настройка до первого refresh законна")
        void unknownModelPasses() {
            LlmProvider p = provider("mine");
            stubChain(LlmPurpose.IMAGE, binding(p, "hand-entered", LlmPurpose.IMAGE, 0));
            stubProviders(p);
            stubRows();
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE);

            assertEquals("hand-entered", resolved.model());
            assertTrue(resolved.modelMetadata().isEmpty());
            verify(llmProviderModelRepository, never()).findByLlmProviderIdAndModel(any(), any());
        }

        @Test
        @DisplayName("нет привязок назначения → списки назначения у провайдеров чата")
        void fallsBackToChatProviderLists() {
            LlmProvider p = provider("my-openrouter");
            p.setPurposePriority(Map.of(LlmPurpose.IMAGE, List.of("first-image", "second-image")));
            stubChain(LlmPurpose.CHAT, binding(p, "chat-model", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows(alive(p, "first-image", List.of("text"), List.of("image")),
                    alive(p, "second-image", List.of("text"), List.of("image")));
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE);

            assertEquals("first-image", resolved.model());
            assertFalse(resolved.platformFallback());
        }

        @Test
        @DisplayName("модель без нужной модальности в списке провайдера пропускается")
        void skipsWrongModalityInProviderList() {
            LlmProvider p = provider("mine");
            p.setPurposePriority(Map.of(LlmPurpose.IMAGE, List.of("chat-model", "painter")));
            stubChain(LlmPurpose.CHAT, binding(p, "chat-model", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows(textModel(p, "chat-model"),
                    alive(p, "painter", List.of("text"), List.of("image")));
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            assertEquals("painter", resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE).model());
        }

        @Test
        @DisplayName("пустой список у своего провайдера выпадает из цепочки, а не останавливает её")
        void emptyListSkipsToTheNextOwnProvider() {
            LlmProvider first = provider("first");
            first.setPurposePriority(Map.of(LlmPurpose.IMAGE, List.of()));
            LlmProvider second = provider("second");
            second.setPurposePriority(Map.of(LlmPurpose.IMAGE, List.of("painter")));
            stubChain(LlmPurpose.CHAT,
                    binding(first, "chat-1", LlmPurpose.CHAT, 0),
                    binding(second, "chat-2", LlmPurpose.CHAT, 1));
            stubProviders(first, second);
            stubRows(alive(second, "painter", List.of("text"), List.of("image")));
            when(llmProviderService.decryptApiKey(second)).thenReturn("sk-key");

            assertEquals("painter", resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE).model());
        }

        @Test
        @DisplayName("PLATFORM-агент: только platform_llms[IMAGE], CHAT-привязки не читаются")
        void platformMediaChain() {
            platformAgent();
            LlmProvider platform = platformProvider();
            stubPlatformChain(LlmPurpose.IMAGE,
                    platformBinding(platform, "painter", LlmPurpose.IMAGE, 0));
            stubProviders(platform);
            stubRows(alive(platform, "painter", List.of("text"), List.of("image")));
            when(llmProviderService.decryptApiKey(platform)).thenReturn("sk-platform");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE);

            assertEquals("painter", resolved.model());
            assertTrue(resolved.platformFallback());
            verifyNoInteractions(agentLlmRepository);
        }

        @Test
        @DisplayName("пустая платформенная медиа-цепочка не уходит в CHAT")
        void platformMediaDoesNotFallBackToChat() {
            platformAgent();
            stubNoPlatformChain(LlmPurpose.IMAGE);

            NoCapableModelException e = assertThrows(NoCapableModelException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE));
            assertTrue(e.getMessage().contains("declares no IMAGE models"), e.getMessage());
            assertTrue(e.getMessage().contains("platform admin"), e.getMessage());
            assertFalse(e.getMessage().contains("Bind a IMAGE model"), e.getMessage());
            verify(llmProviderService, never()).decryptApiKey(any());
            verifyNoInteractions(llmProviderModelRepository);
        }

        @Test
        @DisplayName("BYOK без медиа-моделей → текст предлагает переключить агента на платформу")
        void byokMediaHintSuggestsPlatform() {
            NoCapableModelException e = assertThrows(NoCapableModelException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE));

            assertTrue(e.getMessage().contains("Bind a IMAGE model"), e.getMessage());
            assertTrue(e.getMessage().contains("IMAGE list"), e.getMessage());
            assertTrue(e.getMessage().contains("switch the agent to the platform"), e.getMessage());
        }

        @Test
        @DisplayName("явные медиа-привязки закрыты: платформа не подставляется")
        void explicitMediaChainNeverReachesPlatform() {
            LlmProvider p = provider("mine");
            stubChain(LlmPurpose.IMAGE, binding(p, "text-only", LlmPurpose.IMAGE, 0));
            stubProviders(p);
            stubRows(textModel(p, "text-only"));

            assertThrows(NoCapableModelException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE));
            verifyNoInteractions(platformLlmRepository);
        }

        @Test
        @DisplayName("метаданные листинга читаются только для победителя медиа-цепочки")
        void mediaMetadataFetchedForWinnerOnly() {
            LlmProvider p = provider("mine");
            Map<String, Object> raw = Map.of("top_provider",
                    Map.of("parameters", Map.of("aspect_ratio", Map.of("default", "1:1"))));
            stubChain(LlmPurpose.IMAGE,
                    binding(p, "text-only", LlmPurpose.IMAGE, 0),
                    binding(p, "painter", LlmPurpose.IMAGE, 1));
            stubProviders(p);
            stubRows(textModel(p, "text-only"),
                    alive(p, "painter", List.of("text"), List.of("image")));
            stubRawMetadata(p, "painter", raw);
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE);

            assertEquals("painter", resolved.model());
            assertEquals(raw, resolved.modelMetadata());
            verify(llmProviderModelRepository).findByLlmProviderIdAndModel(p.getId(), "painter");
            verify(llmProviderModelRepository, never())
                    .findByLlmProviderIdAndModel(p.getId(), "text-only");
        }

        @Test
        @DisplayName("BYOK-медиа: регистр целиком не читается, строки — одной пакетной выборкой")
        void byokMediaUsesBatchNotFullRegistry() {
            LlmProvider p = provider("my-openrouter");
            p.setPurposePriority(Map.of(LlmPurpose.IMAGE, List.of("painter")));
            stubChain(LlmPurpose.CHAT, binding(p, "chat-model", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows(alive(p, "painter", List.of("text"), List.of("image")));
            Map<String, Object> raw = Map.of("id", "painter");
            stubRawMetadata(p, "painter", raw);
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE);

            assertEquals("painter", resolved.model());
            assertEquals(raw, resolved.modelMetadata());
            verify(agentLlmRepository, times(1)).findAllByAgentIdOrderByPurposeAscPriorityAsc(agentId);
            verify(llmProviderRepository, times(1)).findAllByIdIn(List.of(p.getId()));
            verify(llmProviderModelRepository, times(1))
                    .findRowsForCandidates(anyCollection(), anyCollection());
            verify(llmProviderModelRepository, never()).findAllByLlmProviderIdOrderByModel(any());
        }
    }

    // ---- extra_body ------------------------------------------------------------------------

    @Nested
    @DisplayName("дефолты из реестра — max_tokens под обоими уровнями extra_body")
    class RegistryDefaults {

        private static LlmModelRow row(Integer maxOut, Integer context, List<String> supported) {
            return new LlmModelRow(null, "m", LlmProviderModelStatus.AVAILABLE, null, null,
                    maxOut, context, supported, null);
        }

        @Test
        @DisplayName("лимит модели ниже потолка и половины окна уходит как есть")
        void smallLimitAsIs() {
            assertEquals(Map.of("max_tokens", 8192),
                    LlmCredentialsResolver.registryDefaults(row(8192, 131072, List.of("max_tokens"))));
        }

        @Test
        @DisplayName("огромный лимит листинга срезается потолком")
        void cappedAtCeiling() {
            assertEquals(Map.of("max_tokens", LlmCredentialsResolver.MAX_TOKENS_CAP),
                    LlmCredentialsResolver.registryDefaults(row(384000, 1048576, List.of("max_tokens"))));
        }

        @Test
        @DisplayName("лимит, равный окну, срезается до половины окна — вторая половина под промпт")
        void halfOfContext() {
            assertEquals(Map.of("max_tokens", 16384),
                    LlmCredentialsResolver.registryDefaults(row(32768, 32768, List.of("max_tokens"))));
        }

        @Test
        @DisplayName("модель знает только max_completion_tokens → ключ берётся он")
        void completionTokensKey() {
            assertEquals(Map.of("max_completion_tokens", 8192), LlmCredentialsResolver.registryDefaults(
                    row(8192, null, List.of("max_completion_tokens", "tools"))));
        }

        @Test
        @DisplayName("нет строки, лимита или списка параметров — ничего не шлём")
        void unknownSendsNothing() {
            assertTrue(LlmCredentialsResolver.registryDefaults(null).isEmpty());
            assertTrue(LlmCredentialsResolver.registryDefaults(row(null, 1000, List.of("max_tokens"))).isEmpty());
            assertTrue(LlmCredentialsResolver.registryDefaults(row(8192, 131072, null)).isEmpty());
            assertTrue(LlmCredentialsResolver.registryDefaults(row(8192, 131072, List.of("tools"))).isEmpty());
        }

        private LlmProvider bindChat(Map<String, Object> providerExtra, Integer maxOut,
                                     Integer context, List<String> supported,
                                     Map<String, Object> modelExtra) {
            LlmProvider bound = provider("my-openrouter");
            bound.setExtraBody(providerExtra);
            stubChain(LlmPurpose.CHAT, binding(bound, "m", LlmPurpose.CHAT, 0));
            stubProviders(bound);
            when(llmProviderService.decryptApiKey(bound)).thenReturn("sk-key");
            stubRows(new LlmModelRow(bound.getId(), "m", LlmProviderModelStatus.AVAILABLE,
                    null, null, maxOut, context, supported, modelExtra));
            return bound;
        }

        @Test
        @DisplayName("resolveFor(CHAT) кладёт дефолт под extra_body провайдера")
        void chatGetsDefault() {
            bindChat(Map.of("provider", Map.of("sort", "throughput")),
                    8192, 131072, List.of("max_tokens"), null);

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.CHAT);

            assertEquals(Map.of("max_tokens", 8192, "provider", Map.of("sort", "throughput")),
                    resolved.extraBody());
            assertTrue(resolved.modelMetadata().isEmpty());
            verify(llmProviderModelRepository, never()).findByLlmProviderIdAndModel(any(), any());
        }

        @Test
        @DisplayName("extra_body провайдера и модели перебивают дефолт, null модели его убирает")
        void extraBodyOverrides() {
            LlmProvider bound = provider("my-openrouter");
            bound.setExtraBody(Map.of("max_tokens", 64000));
            stubChain(LlmPurpose.CHAT, binding(bound, "m", LlmPurpose.CHAT, 0));
            stubProviders(bound);
            when(llmProviderService.decryptApiKey(bound)).thenReturn("sk-key");
            Map<String, Object> modelExtra = new java.util.HashMap<>();
            modelExtra.put("max_tokens", null);
            when(llmProviderModelRepository.findRowsForCandidates(anyCollection(), anyCollection()))
                    .thenReturn(List.of(new LlmModelRow(bound.getId(), "m",
                                    LlmProviderModelStatus.AVAILABLE, null, null,
                                    8192, 131072, List.of("max_tokens"), modelExtra)),
                            List.of(new LlmModelRow(bound.getId(), "m",
                                    LlmProviderModelStatus.AVAILABLE, null, null,
                                    8192, 131072, List.of("max_tokens"),
                                    Map.of("max_tokens", 100000))));

            assertFalse(resolver.resolveFor(agentId, userId, LlmPurpose.CHAT).extraBody()
                    .containsKey("max_tokens"));
            assertEquals(100000, resolver.resolveFor(agentId, userId, LlmPurpose.CHAT)
                    .extraBody().get("max_tokens"));
        }

        @Test
        @DisplayName("медиа-назначения дефолт не получают — их тело может уйти не в chat/completions")
        void mediaWithoutDefault() {
            LlmProvider p = provider("my-openrouter");
            stubChain(LlmPurpose.IMAGE, binding(p, "m", LlmPurpose.IMAGE, 0));
            stubProviders(p);
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk-key");
            stubRows(new LlmModelRow(p.getId(), "m", LlmProviderModelStatus.AVAILABLE,
                    null, null, 8192, 131072, List.of("max_tokens"), null));

            assertTrue(resolver.resolveFor(agentId, userId, LlmPurpose.IMAGE).extraBody().isEmpty());
        }
    }

    // ---- пакетная загрузка строк -----------------------------------------------------------

    @Nested
    @DisplayName("пакетная загрузка строк реестра")
    class BatchRows {

        @Test
        @DisplayName("одна выборка на объединение пар (провайдер, модель); полный реестр не читается")
        void batchRowsFetchedOnceForUnionOfPairs() {
            LlmProvider first = provider("first");
            LlmProvider second = provider("second");
            stubChain(LlmPurpose.CHAT,
                    binding(first, "m-one", LlmPurpose.CHAT, 0),
                    binding(second, "m-two", LlmPurpose.CHAT, 1));
            stubProviders(first, second);
            stubRows(row(first, "m-one", List.of("text"), List.of("text"),
                            LlmProviderModelStatus.UNAVAILABLE),
                    textModel(second, "m-two"));
            when(llmProviderService.decryptApiKey(second)).thenReturn("sk-second");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.CHAT);

            assertEquals("m-two", resolved.model());
            ArgumentCaptor<Collection<UUID>> providersCaptor = providerIdCaptor();
            ArgumentCaptor<Collection<String>> modelsCaptor = modelCaptor();
            verify(llmProviderModelRepository, times(1))
                    .findRowsForCandidates(providersCaptor.capture(), modelsCaptor.capture());
            assertEquals(Set.of(first.getId(), second.getId()),
                    Set.copyOf(providersCaptor.getValue()));
            assertEquals(Set.of("m-one", "m-two"), Set.copyOf(modelsCaptor.getValue()));
            verify(llmProviderModelRepository, never()).findAllByLlmProviderIdOrderByModel(any());
            verify(llmProviderModelRepository, never()).findByLlmProviderIdAndModel(any(), any());
        }

        @Test
        @DisplayName("строки ключуются парой (провайдер, модель) — одинаковое имя у разных провайдеров не путается")
        void rowsKeyedByProviderAndModel() {
            LlmProvider first = provider("first");
            LlmProvider second = provider("second");
            stubChain(LlmPurpose.CHAT,
                    binding(first, "shared", LlmPurpose.CHAT, 0),
                    binding(second, "shared", LlmPurpose.CHAT, 1));
            stubProviders(first, second);
            stubRows(row(first, "shared", List.of("text"), List.of("text"),
                            LlmProviderModelStatus.UNAVAILABLE),
                    textModel(second, "shared"));
            when(llmProviderService.decryptApiKey(second)).thenReturn("sk-second");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.CHAT);

            assertEquals("shared", resolved.model());
            assertEquals(second, resolved.provider());
        }

        @Test
        @DisplayName("выключенный провайдер исключён из пакетного запроса, но учтён в причинах отказа")
        void disabledProviderExcludedFromBatchYetAccounted() {
            LlmProvider disabled = provider("off");
            disabled.setEnabled(false);
            LlmProvider enabled = provider("on");
            stubChain(LlmPurpose.CHAT,
                    binding(disabled, "dead", LlmPurpose.CHAT, 0),
                    binding(enabled, "gone", LlmPurpose.CHAT, 1));
            stubProviders(disabled, enabled);
            stubRows(row(enabled, "gone", List.of("text"), List.of("text"),
                    LlmProviderModelStatus.UNAVAILABLE));

            NotFoundStatusException e = assertThrows(NotFoundStatusException.class,
                    () -> resolver.resolveFor(agentId, userId, LlmPurpose.CHAT));

            assertTrue(e.getMessage().contains("provider 'off' is disabled"), e.getMessage());
            ArgumentCaptor<Collection<UUID>> providersCaptor = providerIdCaptor();
            ArgumentCaptor<Collection<String>> modelsCaptor = modelCaptor();
            verify(llmProviderModelRepository).findRowsForCandidates(
                    providersCaptor.capture(), modelsCaptor.capture());
            assertEquals(List.of(enabled.getId()), List.copyOf(providersCaptor.getValue()));
            assertEquals(List.of("gone"), List.copyOf(modelsCaptor.getValue()));
        }

        @Test
        @DisplayName("модель без строки в реестре остаётся null: текстовый вызов проходит с пустыми метаданными")
        void unknownModelRowStaysNull() {
            LlmProvider p = provider("p");
            stubChain(LlmPurpose.CHAT, binding(p, "unknown", LlmPurpose.CHAT, 0));
            stubProviders(p);
            stubRows();
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.CHAT);

            assertEquals("unknown", resolved.model());
            assertTrue(resolved.inputModalities().isEmpty());
            assertTrue(resolved.outputModalities().isEmpty());
            assertTrue(resolved.extraBody().isEmpty());
            assertTrue(resolved.modelMetadata().isEmpty());
            verify(llmProviderModelRepository, never()).findByLlmProviderIdAndModel(any(), any());
        }

        @Test
        @DisplayName("текстовые назначения не читают raw_metadata — метаданные всегда пусты")
        void textPurposeNeverLoadsModelMetadata() {
            LlmProvider p = provider("p");
            stubChain(LlmPurpose.ROUTINE, binding(p, "m", LlmPurpose.ROUTINE, 0));
            stubProviders(p);
            stubRows(textModel(p, "m"));
            when(llmProviderService.decryptApiKey(p)).thenReturn("sk");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE);

            assertTrue(resolved.modelMetadata().isEmpty());
            verify(llmProviderModelRepository, never()).findByLlmProviderIdAndModel(any(), any());
        }

        @Test
        @DisplayName("PLATFORM ROUTINE: провайдеры и строки обеих цепочек — по одной выборке, порядок routine→chat")
        void platformRoutineCombinesProvidersAndRows() {
            platformAgent();
            LlmProvider routineProvider = platformProvider("platform-routine");
            LlmProvider chatProvider = platformProvider("platform-chat");
            stubPlatformChain(LlmPurpose.ROUTINE,
                    platformBinding(routineProvider, "cheap", LlmPurpose.ROUTINE, 0));
            stubPlatformChain(LlmPurpose.CHAT,
                    platformBinding(chatProvider, "chat", LlmPurpose.CHAT, 0));
            stubProviders(routineProvider, chatProvider);
            stubRows(row(routineProvider, "cheap", List.of("text"), List.of("text"),
                            LlmProviderModelStatus.UNAVAILABLE),
                    textModel(chatProvider, "chat"));
            when(llmProviderService.decryptApiKey(chatProvider)).thenReturn("sk-chat");

            ResolvedLlm resolved = resolver.resolveFor(agentId, userId, LlmPurpose.ROUTINE);

            assertEquals("chat", resolved.model());
            assertTrue(resolved.platformFallback());
            verify(llmProviderRepository, times(1))
                    .findAllByIdIn(List.of(routineProvider.getId(), chatProvider.getId()));
            verify(platformLlmRepository, times(1))
                    .findAllByPurposeOrderByPriorityAsc(LlmPurpose.ROUTINE);
            verify(platformLlmRepository, times(1))
                    .findAllByPurposeOrderByPriorityAsc(LlmPurpose.CHAT);
            ArgumentCaptor<Collection<String>> modelsCaptor = modelCaptor();
            verify(llmProviderModelRepository, times(1))
                    .findRowsForCandidates(anyCollection(), modelsCaptor.capture());
            assertEquals(Set.of("cheap", "chat"), Set.copyOf(modelsCaptor.getValue()));
            verify(llmProviderModelRepository, never()).findAllByLlmProviderIdOrderByModel(any());
            verifyNoInteractions(agentLlmRepository);
        }
    }
}
