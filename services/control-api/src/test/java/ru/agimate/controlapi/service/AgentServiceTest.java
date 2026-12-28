package ru.agimate.controlapi.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.common.rest.error.ValidationErrorStatusException;
import ru.agimate.controlapi.database.entities.AgentSkill;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.connectors.core.ConnectorEnvFactory;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.TriggerProvider;
import ru.agimate.controlapi.connectors.core.dto.TriggerSpec;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.controller.agent.dto.AgentToolResponse;
import ru.agimate.controlapi.controller.agent.dto.AgentTriggerResponse;
import ru.agimate.controlapi.controller.manage.dto.AgentResponse;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.AgentPreset;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.ConnectionTrigger;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.enums.DefinitionBinding;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.service.connection.AgentConnectionAccess;
import ru.agimate.controlapi.database.repositories.AgentPresetRepository;
import ru.agimate.controlapi.database.repositories.AppRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectionTriggerRepository;
import ru.agimate.controlapi.database.repositories.ConnectorRepository;
import ru.agimate.controlapi.database.enums.ContentLanguage;
import ru.agimate.controlapi.service.seed.ContentLanguageResolver;
import ru.agimate.controlapi.controller.manage.dto.PatchAgentRequest;
import ru.agimate.controlapi.controller.manage.dto.UpdateAgentRequest;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgenticTeam;
import ru.agimate.controlapi.database.entities.Channel;
import ru.agimate.controlapi.database.entities.Skill;
import ru.agimate.controlapi.database.enums.AgentType;
import ru.agimate.controlapi.database.enums.LlmSource;
import ru.agimate.controlapi.database.repositories.AgentRepository;
import ru.agimate.controlapi.database.repositories.AgentSkillRepository;
import ru.agimate.controlapi.database.repositories.AgenticTeamRepository;
import ru.agimate.controlapi.database.repositories.ChannelRepository;
import ru.agimate.controlapi.database.repositories.SecretRepository;
import ru.agimate.controlapi.database.repositories.SkillRepository;
import ru.agimate.controlapi.service.dto.agent.AgentCreateCommand;
import ru.agimate.controlapi.service.dto.agent.AgentUpdateCommand;
import ru.agimate.controlapi.service.dto.agent.TeamChange;
import ru.agimate.controlapi.service.http.PublicOnlyHttp;
import ru.agimate.controlapi.service.tool.AgentToolCatalogService;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AgentService")
class AgentServiceTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID SECRET_ID = UUID.randomUUID();

    @Mock
    private AgentRepository agentRepository;
    @Mock
    private ChannelRepository channelRepository;
    @Mock
    private AgentDeliveryService agentDeliveryService;
    @Mock
    private AgentSkillRepository agentSkillRepository;
    @Mock
    private AgentLlmService agentLlmService;
    @Mock
    private SecretRepository secretRepository;
    @Mock
    private SkillRepository skillRepository;
    @Mock
    private AgentSkillService agentSkillService;
    @Mock
    private AgenticTeamRepository agenticTeamRepository;
    @Mock
    private AgentPresetRepository agentPresetRepository;
    @Mock
    private ContentLanguageResolver contentLanguageResolver;
    @Mock
    private AgentStarterService agentStarterService;
    @Mock
    private AgentConnectionAccess connectionAccess;
    @Mock
    private ConnectionRepository connectionRepository;
    @Mock
    private ConnectorRepository connectorRepository;
    @Mock
    private AgentToolCatalogService agentToolCatalogService;
    @Mock
    private ConnectorRegistry connectorRegistry;
    @Mock
    private ConnectionTriggerRepository connectionTriggerRepository;
    @Mock
    private ConnectionAccessEvaluator accessEvaluator;
    /** Настоящий, не мок: гард адреса — часть проверяемого здесь поведения, и он ничего не стоит. */
    @Spy
    private PublicOnlyHttp publicOnlyHttp = new PublicOnlyHttp(false);

    @InjectMocks
    private AgentService service;

    private final Agent agent = Agent.builder()
            .id(AGENT_ID).userId(USER_ID).name("agent").type(AgentType.CENTRIFUGO)
            // The response masks the key id, so it has to look like one
            .keyId("Z3h5YWJjZGVl").keyHash("hash").build();

    @BeforeEach
    void setUp() {
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.of(agent));
        when(agentRepository.save(any(Agent.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(agentSkillRepository.findSkillSummariesByAgentIdIn(any())).thenReturn(List.of());
        when(agentLlmService.listForAgents(anyList())).thenReturn(Map.of());
        when(agentDeliveryService.supportsPush(AgentType.MCP)).thenReturn(false);
        when(agentDeliveryService.supportsPush(AgentType.CENTRIFUGO)).thenReturn(true);
        when(agentDeliveryService.supportsPush(AgentType.GENERIC)).thenReturn(true);
        when(agentDeliveryService.supportsPush(AgentType.WEBHOOK)).thenReturn(true);
        when(channelRepository.findByAgentIdAndDeletedAtIsNullOrderByCreatedAtDesc(AGENT_ID))
                .thenReturn(List.of());
        lenient().when(contentLanguageResolver.defaultLanguage()).thenReturn(ContentLanguage.RU);
    }

    @Nested
    @DisplayName("create — язык агента")
    class CreateLanguage {

        private final ArgumentCaptor<Agent> saved = ArgumentCaptor.forClass(Agent.class);

        @Test
        @DisplayName("без пресета — язык вызывающего")
        void withoutPresetTakesCallerLanguage() {
            service.create(USER_ID, new AgentCreateCommand("agent", null, null, AgentType.GENERIC,
                    null, null, null, null, null, ContentLanguage.EN));

            verify(agentRepository).save(saved.capture());
            assertEquals(ContentLanguage.EN, saved.getValue().getLanguage());
        }

        @Test
        @DisplayName("язык не передан — дефолтный")
        void noLanguageTakesDefault() {
            service.create(USER_ID, new AgentCreateCommand("agent", null, null, AgentType.GENERIC,
                    null, null, null, null, null, null));

            verify(agentRepository).save(saved.capture());
            assertEquals(ContentLanguage.RU, saved.getValue().getLanguage());
        }

        @Test
        @DisplayName("из пресета — пресет ищется в каталоге вызывающего, не в дефолтном")
        void fromPresetLooksUpCallerCatalogue() {
            when(agentPresetRepository.findByNameAndLanguage("coder", ContentLanguage.EN)).thenReturn(Optional.of(
                    AgentPreset.builder().name("coder").language(ContentLanguage.EN).build()));

            service.create(USER_ID, new AgentCreateCommand("agent", null, null, AgentType.GENERIC,
                    null, null, null, null, "coder", ContentLanguage.EN));

            verify(agentRepository).save(saved.capture());
            assertEquals(ContentLanguage.EN, saved.getValue().getLanguage());
            assertEquals("coder", saved.getValue().getPresetName());
        }

        @Test
        @DisplayName("пресета нет в каталоге вызывающего → 400, даже если он есть в дефолтном")
        void unknownPreset() {
            lenient().when(agentPresetRepository.findByNameAndLanguage("ghost", ContentLanguage.RU)).thenReturn(
                    Optional.of(AgentPreset.builder().name("ghost").language(ContentLanguage.RU).build()));
            when(agentPresetRepository.findByNameAndLanguage("ghost", ContentLanguage.EN)).thenReturn(Optional.empty());

            assertThrows(BadRequestStatusException.class, () -> service.create(USER_ID, new AgentCreateCommand(
                    "agent", null, null, AgentType.GENERIC, null, null, null, null, "ghost", ContentLanguage.EN)));
        }
    }

    @Nested
    @DisplayName("create — агент в команде")
    class CreateInTeam {

        private final UUID teamId = UUID.randomUUID();
        private final UUID agentsSkillId = UUID.randomUUID();
        private final UUID boardSkillId = UUID.randomUUID();
        private final UUID otherSkillId = UUID.randomUUID();

        @BeforeEach
        void team() {
            when(agenticTeamRepository.findById(teamId)).thenReturn(Optional.of(
                    AgenticTeam.builder().id(teamId).userId(USER_ID).build()));
            when(agentRepository.save(any(Agent.class))).thenAnswer(invocation -> {
                Agent saved = invocation.getArgument(0);
                saved.setId(AGENT_ID);
                return saved;
            });
            when(agentSkillRepository.findByAgentId(AGENT_ID)).thenReturn(List.of());
            // The agent's language is the caller's (EN): the team skill is looked up in it.
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "agents", ContentLanguage.EN))
                    .thenReturn(Optional.of(Skill.builder().id(agentsSkillId).name("agents").build()));
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "board", ContentLanguage.EN))
                    .thenReturn(Optional.of(Skill.builder().id(boardSkillId).name("board").build()));
        }

        private AgentCreateCommand command(UUID team, List<UUID> skillIds) {
            return new AgentCreateCommand("agent", null, null, AgentType.GENERIC, null, null, team, skillIds, null,
                    ContentLanguage.EN);
        }

        private static AgentSkill binding(UUID skillId) {
            return AgentSkill.builder().id(UUID.randomUUID()).agentId(AGENT_ID).skillId(skillId)
                    .userId(USER_ID).build();
        }

        @Test
        @DisplayName("созданный в команде получает навыки agents и board вместе с навыками мастера")
        void teamAgentGetsTeamSkills() {
            service.create(USER_ID, command(teamId, List.of(otherSkillId)));

            verify(agentSkillService).create(AGENT_ID, otherSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("мастер уже выбрал agents — второй раз не привязывается, board привязывается")
        void noDuplicateWhenAgentsChosen() {
            when(agentSkillRepository.findByAgentId(AGENT_ID)).thenReturn(List.of(binding(agentsSkillId)));
            when(skillRepository.findByIdInNotDeleted(anyCollection()))
                    .thenReturn(List.of(Skill.builder().id(agentsSkillId).name("agents").build()));

            service.create(USER_ID, command(teamId, List.of(agentsSkillId)));

            verify(agentSkillService, times(1)).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService, times(1)).create(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("мастер уже выбрал board — board не дублируется, agents привязывается")
        void noDuplicateWhenBoardChosen() {
            when(agentSkillRepository.findByAgentId(AGENT_ID)).thenReturn(List.of(binding(boardSkillId)));
            when(skillRepository.findByIdInNotDeleted(anyCollection()))
                    .thenReturn(List.of(Skill.builder().id(boardSkillId).name("board").build()));

            service.create(USER_ID, command(teamId, List.of(boardSkillId)));

            verify(agentSkillService, times(1)).create(AGENT_ID, boardSkillId, USER_ID);
            verify(agentSkillService, times(1)).create(AGENT_ID, agentsSkillId, USER_ID);
        }

        @Test
        @DisplayName("пользовательский навык с именем agents — нет 409, системный agents пропущен")
        void ownAgentsSkillWins() {
            UUID ownSkillId = UUID.randomUUID();
            when(agentSkillRepository.findByAgentId(AGENT_ID)).thenReturn(List.of(binding(ownSkillId)));
            when(skillRepository.findByIdInNotDeleted(anyCollection())).thenReturn(List.of(
                    Skill.builder().id(ownSkillId).name("agents").userId(USER_ID).build()));

            service.create(USER_ID, command(teamId, List.of(ownSkillId)));

            verify(agentSkillService, never()).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("без команды навыки не привязываются; без сида — создание не падает")
        void withoutTeamOrSeed() {
            service.create(USER_ID, command(null, null));
            verify(agentSkillService, never()).create(any(), any(), any());

            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "agents", ContentLanguage.EN))
                    .thenReturn(Optional.empty());
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "board", ContentLanguage.EN))
                    .thenReturn(Optional.empty());
            service.create(USER_ID, command(teamId, null));
            verify(agentSkillService, never()).create(any(), any(), any());
        }
    }

    @Nested
    @DisplayName("команда агента — назначение и исключение")
    class TeamMembership {

        private final UUID teamId = UUID.randomUUID();
        private final UUID agentsSkillId = UUID.randomUUID();
        private final UUID boardSkillId = UUID.randomUUID();

        @BeforeEach
        void team() {
            when(agenticTeamRepository.findById(teamId)).thenReturn(Optional.of(
                    AgenticTeam.builder().id(teamId).userId(USER_ID).name("team").build()));
            when(agentSkillRepository.findByAgentId(AGENT_ID)).thenReturn(List.of());
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "agents", ContentLanguage.EN))
                    .thenReturn(Optional.of(Skill.builder().id(agentsSkillId).name("agents").build()));
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "board", ContentLanguage.EN))
                    .thenReturn(Optional.of(Skill.builder().id(boardSkillId).name("board").build()));
        }

        private static AgentSkill binding(UUID skillId) {
            return AgentSkill.builder().id(UUID.randomUUID()).agentId(AGENT_ID).skillId(skillId)
                    .userId(USER_ID).build();
        }

        private void bindBothSystemSkills() {
            when(agentSkillRepository.findByAgentId(AGENT_ID))
                    .thenReturn(List.of(binding(agentsSkillId), binding(boardSkillId)));
            when(skillRepository.findByIdInNotDeleted(anyCollection())).thenReturn(List.of(
                    Skill.builder().id(agentsSkillId).name("agents")
                            .userId(SystemSkillBootstrap.SYSTEM_USER_ID).build(),
                    Skill.builder().id(boardSkillId).name("board")
                            .userId(SystemSkillBootstrap.SYSTEM_USER_ID).build()));
        }

        @Test
        @DisplayName("assignToTeam: агент без навыков, язык EN — привязываются agents и board")
        void assignBindsBothTeamSkills() {
            agent.setLanguage(ContentLanguage.EN);

            service.assignToTeam(AGENT_ID, USER_ID, teamId);

            assertEquals(teamId, agent.getAgenticTeamId());
            verify(agentSkillService).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("assignToTeam: язык агента null — навыки ищутся в дефолтном (RU)")
        void assignNullLanguageUsesDefault() {
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "agents", ContentLanguage.RU))
                    .thenReturn(Optional.of(Skill.builder().id(agentsSkillId).name("agents").build()));
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "board", ContentLanguage.RU))
                    .thenReturn(Optional.of(Skill.builder().id(boardSkillId).name("board").build()));

            service.assignToTeam(AGENT_ID, USER_ID, teamId);

            verify(agentSkillService).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("assignToTeam: чужая команда — 403, агент не сохранён, навыки не тронуты")
        void assignForeignTeam() {
            UUID foreignTeam = UUID.randomUUID();
            when(agenticTeamRepository.findById(foreignTeam)).thenReturn(Optional.of(
                    AgenticTeam.builder().id(foreignTeam).userId(UUID.randomUUID()).build()));

            assertThrows(ForbiddenStatusException.class,
                    () -> service.assignToTeam(AGENT_ID, USER_ID, foreignTeam));

            verify(agentRepository, never()).save(any());
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("assignToTeam: команды нет — 404, агент не сохранён")
        void assignMissingTeam() {
            UUID missingTeam = UUID.randomUUID();
            when(agenticTeamRepository.findById(missingTeam)).thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class,
                    () -> service.assignToTeam(AGENT_ID, USER_ID, missingTeam));

            verify(agentRepository, never()).save(any());
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("assignToTeam: board не засеян — привязывается только agents, исключения нет")
        void assignSkipsUnseededSkill() {
            agent.setLanguage(ContentLanguage.EN);
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "board", ContentLanguage.EN))
                    .thenReturn(Optional.empty());

            service.assignToTeam(AGENT_ID, USER_ID, teamId);

            assertEquals(teamId, agent.getAgenticTeamId());
            verify(agentSkillService).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService, never()).create(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("assignToTeam: оба навыка не засеяны — команда записана, привязок нет")
        void assignSkipsAllUnseededSkills() {
            agent.setLanguage(ContentLanguage.EN);
            when(skillRepository.findByNameInLanguage(any(), any(), any())).thenReturn(Optional.empty());

            service.assignToTeam(AGENT_ID, USER_ID, teamId);

            assertEquals(teamId, agent.getAgenticTeamId());
            verify(agentSkillService, never()).create(any(), any(), any());
        }

        @Test
        @DisplayName("assignToTeam: уже в этой команде без навыков — не сохраняем, но навыки привязываем")
        void assignSameTeamHealsSkills() {
            agent.setAgenticTeamId(teamId);
            agent.setLanguage(ContentLanguage.EN);

            service.assignToTeam(AGENT_ID, USER_ID, teamId);

            assertEquals(teamId, agent.getAgenticTeamId());
            verify(agentRepository, never()).save(any());
            verify(agentSkillService).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("assignToTeam: уже есть системный agents — agents пропущен, board привязан")
        void assignSkipsExistingAgentsSkill() {
            agent.setLanguage(ContentLanguage.EN);
            when(agentSkillRepository.findByAgentId(AGENT_ID)).thenReturn(List.of(binding(agentsSkillId)));
            when(skillRepository.findByIdInNotDeleted(anyCollection()))
                    .thenReturn(List.of(Skill.builder().id(agentsSkillId).name("agents").build()));

            service.assignToTeam(AGENT_ID, USER_ID, teamId);

            verify(agentSkillService, never()).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("assignToTeam: уже есть оба системных навыка — create не вызывается")
        void assignSkipsWhenBothBound() {
            agent.setLanguage(ContentLanguage.EN);
            bindBothSystemSkills();

            service.assignToTeam(AGENT_ID, USER_ID, teamId);

            verify(agentSkillService, never()).create(any(), any(), any());
        }

        @Test
        @DisplayName("assignToTeam: перевод из команды A в B — навыки не перепривязываются")
        void assignMoveBetweenTeams() {
            agent.setAgenticTeamId(UUID.randomUUID());
            agent.setLanguage(ContentLanguage.EN);
            bindBothSystemSkills();

            service.assignToTeam(AGENT_ID, USER_ID, teamId);

            assertEquals(teamId, agent.getAgenticTeamId());
            verify(agentRepository).save(agent);
            verify(agentSkillService, never()).create(any(), any(), any());
        }

        @Test
        @DisplayName("assignToTeam: конфликт привязки навыка не глотается")
        void assignPropagatesConflict() {
            agent.setLanguage(ContentLanguage.EN);
            doThrow(new ConflictStatusException("Skill is already bound to this agent"))
                    .when(agentSkillService).create(any(), any(), any());

            assertThrows(ConflictStatusException.class,
                    () -> service.assignToTeam(AGENT_ID, USER_ID, teamId));
        }

        @Test
        @DisplayName("removeFromTeam: снимаются системные agents и board")
        void removeUnbindsBothTeamSkills() {
            agent.setAgenticTeamId(teamId);
            bindBothSystemSkills();

            service.removeFromTeam(AGENT_ID, USER_ID, teamId);

            assertNull(agent.getAgenticTeamId());
            verify(agentSkillService).delete(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).delete(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("removeFromTeam: пользовательский одноимённый навык не снимается")
        void removeLeavesOwnSkill() {
            UUID ownSkillId = UUID.randomUUID();
            agent.setAgenticTeamId(teamId);
            when(agentSkillRepository.findByAgentId(AGENT_ID)).thenReturn(List.of(binding(ownSkillId)));
            when(skillRepository.findByIdInNotDeleted(anyCollection())).thenReturn(List.of(
                    Skill.builder().id(ownSkillId).name("agents").userId(USER_ID).build()));

            service.removeFromTeam(AGENT_ID, USER_ID, teamId);

            assertNull(agent.getAgenticTeamId());
            verify(agentSkillService, never()).delete(any(), any(), any());
        }

        @Test
        @DisplayName("removeFromTeam: агент в другой команде — no-op")
        void removeWrongTeam() {
            agent.setAgenticTeamId(UUID.randomUUID());
            bindBothSystemSkills();

            service.removeFromTeam(AGENT_ID, USER_ID, teamId);

            assertTrue(agent.getAgenticTeamId() != null);
            verify(agentRepository, never()).save(any());
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("removeFromTeam: агент без команды — no-op")
        void removeNoTeam() {
            service.removeFromTeam(AGENT_ID, USER_ID, teamId);

            verify(agentRepository, never()).save(any());
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("removeFromTeam: агент в команде без навыков — команда очищена, delete не вызван")
        void removeLegacyAgentWithoutSkills() {
            agent.setAgenticTeamId(teamId);

            service.removeFromTeam(AGENT_ID, USER_ID, teamId);

            assertNull(agent.getAgenticTeamId());
            verify(agentRepository).save(agent);
            verify(agentSkillService, never()).delete(any(), any(), any());
        }
    }

    @Nested
    @DisplayName("patch — смена команды в той же транзакции")
    class PatchWithTeam {

        private final UUID teamId = UUID.randomUUID();
        private final UUID agentsSkillId = UUID.randomUUID();
        private final UUID boardSkillId = UUID.randomUUID();

        @BeforeEach
        void team() {
            agent.setLanguage(ContentLanguage.EN);
            when(agenticTeamRepository.findById(teamId)).thenReturn(Optional.of(
                    AgenticTeam.builder().id(teamId).userId(USER_ID).name("team").build()));
            when(agentSkillRepository.findByAgentId(AGENT_ID)).thenReturn(List.of());
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "agents", ContentLanguage.EN))
                    .thenReturn(Optional.of(Skill.builder().id(agentsSkillId).name("agents").build()));
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "board", ContentLanguage.EN))
                    .thenReturn(Optional.of(Skill.builder().id(boardSkillId).name("board").build()));
        }

        private AgentUpdateCommand rename(String name) {
            return new AgentUpdateCommand(name, null, null, null, null, null, null);
        }

        private static AgentSkill binding(UUID skillId) {
            return AgentSkill.builder().id(UUID.randomUUID()).agentId(AGENT_ID).skillId(skillId)
                    .userId(USER_ID).build();
        }

        @Test
        @DisplayName("TeamChange(team) + новое имя — одно сохранение, поле и команда применены, навыки привязаны")
        void patchWithTeamAndField() {
            service.patch(AGENT_ID, USER_ID, rename("new name"), new TeamChange(teamId));

            assertEquals("new name", agent.getName());
            assertEquals(teamId, agent.getAgenticTeamId());
            verify(agentRepository, times(1)).save(agent);
            verify(agentSkillService).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("TeamChange(null) у агента в команде — команда и системные навыки сняты, одно сохранение")
        void leaveTeamViaPatch() {
            agent.setAgenticTeamId(teamId);
            when(agentSkillRepository.findByAgentId(AGENT_ID))
                    .thenReturn(List.of(binding(agentsSkillId), binding(boardSkillId)));
            when(skillRepository.findByIdInNotDeleted(anyCollection())).thenReturn(List.of(
                    Skill.builder().id(agentsSkillId).name("agents")
                            .userId(SystemSkillBootstrap.SYSTEM_USER_ID).build(),
                    Skill.builder().id(boardSkillId).name("board")
                            .userId(SystemSkillBootstrap.SYSTEM_USER_ID).build()));

            service.patch(AGENT_ID, USER_ID, rename("new name"), new TeamChange(null));

            assertNull(agent.getAgenticTeamId());
            assertEquals("new name", agent.getName());
            verify(agentRepository, times(1)).save(agent);
            verify(agentSkillService).delete(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).delete(AGENT_ID, boardSkillId, USER_ID);
        }

        @Test
        @DisplayName("TeamChange(null) у агента без команды — навыки не трогаются, сохранение одно")
        void leaveWithoutTeam() {
            service.patch(AGENT_ID, USER_ID, rename("new name"), new TeamChange(null));

            assertNull(agent.getAgenticTeamId());
            verify(agentRepository, times(1)).save(agent);
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("teamChange == null — команда не меняется, навыки не трогаются")
        void patchWithoutTeamChange() {
            agent.setAgenticTeamId(teamId);

            service.patch(AGENT_ID, USER_ID, rename("new name"), null);

            assertEquals(teamId, agent.getAgenticTeamId());
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("трёхаргументный patch делегирует без смены команды")
        void threeArgPatchLeavesTeam() {
            agent.setAgenticTeamId(teamId);

            service.patch(AGENT_ID, USER_ID, new PatchAgentRequest("new name", null, null, null, null, null, null));

            assertEquals(teamId, agent.getAgenticTeamId());
            assertEquals("new name", agent.getName());
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("чужая команда — 403 до сохранения, поля не изменены")
        void foreignTeamRejectedBeforeSave() {
            UUID foreignTeam = UUID.randomUUID();
            when(agenticTeamRepository.findById(foreignTeam)).thenReturn(Optional.of(
                    AgenticTeam.builder().id(foreignTeam).userId(UUID.randomUUID()).build()));

            assertThrows(ForbiddenStatusException.class,
                    () -> service.patch(AGENT_ID, USER_ID, rename("new name"), new TeamChange(foreignTeam)));

            verify(agentRepository, never()).save(any());
            assertEquals("agent", agent.getName());
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("несуществующая команда — 404 до сохранения")
        void missingTeamRejectedBeforeSave() {
            UUID missingTeam = UUID.randomUUID();
            when(agenticTeamRepository.findById(missingTeam)).thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class,
                    () -> service.patch(AGENT_ID, USER_ID, rename("new name"), new TeamChange(missingTeam)));

            verify(agentRepository, never()).save(any());
            assertEquals("agent", agent.getName());
        }

        @Test
        @DisplayName("update (PUT) команду не меняет")
        void updateLeavesTeam() {
            agent.setAgenticTeamId(teamId);

            service.update(AGENT_ID, USER_ID, new UpdateAgentRequest(
                    "new name", null, null, AgentType.CENTRIFUGO, null, null, null));

            assertEquals(teamId, agent.getAgenticTeamId());
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("валидная команда + невалидное соседнее поле — 400 до сохранения, ничего не применено")
        void validTeamWithInvalidSiblingFieldChangesNothing() {
            AgentUpdateCommand invalid = new AgentUpdateCommand(
                    "new name", null, null, AgentType.WEBHOOK, null, null, null);

            assertThrows(ValidationErrorStatusException.class,
                    () -> service.patch(AGENT_ID, USER_ID, invalid, new TeamChange(teamId)));

            verify(agentRepository, never()).save(any());
            assertNull(agent.getAgenticTeamId());
            assertEquals("agent", agent.getName());
            verifyNoInteractions(agentSkillService);
        }

        @Test
        @DisplayName("пустой список привязок — findByIdInNotDeleted не вызывается")
        void emptyBindingsSkipSkillLookup() {
            when(agentSkillRepository.findByAgentId(AGENT_ID)).thenReturn(List.of());

            service.assignToTeam(AGENT_ID, USER_ID, teamId);

            verify(skillRepository, never()).findByIdInNotDeleted(anyCollection());
            verify(agentSkillService).create(AGENT_ID, agentsSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, boardSkillId, USER_ID);
        }
    }

    @Nested
    @DisplayName("update — смена типа агента")
    class Update {

        private UpdateAgentRequest toType(AgentType type) {
            return new UpdateAgentRequest("agent", null, null, type, null, null, null);
        }

        @Test
        @DisplayName("на тип без доставки при живом канале → 400, тип не меняется")
        void refusesWhenChannelsWouldBeOrphaned() {
            when(channelRepository.findByAgentIdAndDeletedAtIsNullOrderByCreatedAtDesc(AGENT_ID))
                    .thenReturn(List.of(mock(Channel.class)));

            assertThrows(BadRequestStatusException.class,
                    () -> service.update(AGENT_ID, USER_ID, toType(AgentType.MCP)));

            verify(agentRepository, never()).save(any());
            assertEquals(AgentType.CENTRIFUGO, agent.getType());
        }

        @Test
        @DisplayName("каналов нет → на тип без доставки переключиться можно")
        void allowsWhenThereAreNoChannels() {
            service.update(AGENT_ID, USER_ID, toType(AgentType.MCP));

            assertEquals(AgentType.MCP, agent.getType());
        }

        @Test
        @DisplayName("каналы есть, но тип с доставкой → проверка не мешает")
        void allowsPushableTypeWithChannels() {
            when(channelRepository.findByAgentIdAndDeletedAtIsNullOrderByCreatedAtDesc(AGENT_ID))
                    .thenReturn(List.of(mock(Channel.class)));

            service.update(AGENT_ID, USER_ID, toType(AgentType.CENTRIFUGO));

            assertEquals(AgentType.CENTRIFUGO, agent.getType());
        }
    }

    @Nested
    @DisplayName("patch — три состояния поля")
    class Patch {

        @BeforeEach
        void fillAgent() {
            agent.setDescription("описание");
            agent.setInstructions("инструкции");
            agent.setEnabled(true);
        }

        private PatchAgentRequest only(String name, String description, String instructions) {
            return new PatchAgentRequest(name, description, instructions, null, null, null, null);
        }

        @Test
        @DisplayName("поля нет в теле → значение сохраняется")
        void absentFieldIsUntouched() {
            service.patch(AGENT_ID, USER_ID, only("новое имя", null, null));

            assertEquals("новое имя", agent.getName());
            assertEquals("описание", agent.getDescription());
            assertEquals("инструкции", agent.getInstructions());
            assertTrue(agent.isEnabled());
        }

        @Test
        @DisplayName("пустая строка → поле очищается")
        void blankFieldIsCleared() {
            service.patch(AGENT_ID, USER_ID, only(null, "", ""));

            assertNull(agent.getDescription());
            assertNull(agent.getInstructions());
            assertEquals("agent", agent.getName());
        }

        @Test
        @DisplayName("enabled=false доезжает, остальное не трогается")
        void enabledIsWritten() {
            service.patch(AGENT_ID, USER_ID,
                    new PatchAgentRequest(null, null, null, null, null, null, false));

            assertFalse(agent.isEnabled());
            assertEquals("описание", agent.getDescription());
        }

        @Test
        @DisplayName("пустое имя → 400, агент без имени не бывает")
        void blankNameIsRejected() {
            assertThrows(ValidationErrorStatusException.class,
                    () -> service.patch(AGENT_ID, USER_ID, only("  ", null, null)));

            assertEquals("agent", agent.getName());
        }

        @Test
        @DisplayName("уход с WEBHOOK → сервер сам зануляет адрес и удаляет секрет заголовка")
        void leavingWebhookClearsTheWebhookPair() {
            agent.setType(AgentType.WEBHOOK);
            agent.setWebhookUrl("https://example.test/hook");
            agent.setWebhookAuthSecretId(SECRET_ID);

            service.patch(AGENT_ID, USER_ID,
                    new PatchAgentRequest(null, null, null, AgentType.GENERIC, null, null, null));

            assertEquals(AgentType.GENERIC, agent.getType());
            assertNull(agent.getWebhookUrl());
            assertNull(agent.getWebhookAuthSecretId());
            verify(secretRepository).deleteById(SECRET_ID);
        }

        @Test
        @DisplayName("переход в WEBHOOK: адрес берётся из базы, если в теле его нет")
        void storedWebhookUrlSatisfiesTheTransition() {
            agent.setWebhookUrl("https://example.test/hook");

            service.patch(AGENT_ID, USER_ID,
                    new PatchAgentRequest(null, null, null, AgentType.WEBHOOK, null, null, null));

            assertEquals(AgentType.WEBHOOK, agent.getType());
            assertEquals("https://example.test/hook", agent.getWebhookUrl());
        }

        @Test
        @DisplayName("адрес внутрь сети отвергается на записи, без резолва имени")
        void privateWebhookUrlIsRejected() {
            assertThrows(ValidationErrorStatusException.class,
                    () -> service.patch(AGENT_ID, USER_ID, new PatchAgentRequest(
                            null, null, null, AgentType.WEBHOOK,
                            "http://169.254.169.254/latest/meta-data/", null, null)));
        }

        @Test
        @DisplayName("переход в WEBHOOK без адреса где бы то ни было → 400")
        void webhookWithoutUrlIsRejected() {
            assertThrows(ValidationErrorStatusException.class,
                    () -> service.patch(AGENT_ID, USER_ID,
                            new PatchAgentRequest(null, null, null, AgentType.WEBHOOK, null, null, null)));

            assertEquals(AgentType.CENTRIFUGO, agent.getType());
        }

        @Test
        @DisplayName("проверка каналов работает и в patch")
        void channelGuardApplies() {
            when(channelRepository.findByAgentIdAndDeletedAtIsNullOrderByCreatedAtDesc(AGENT_ID))
                    .thenReturn(List.of(mock(Channel.class)));

            assertThrows(BadRequestStatusException.class,
                    () -> service.patch(AGENT_ID, USER_ID,
                            new PatchAgentRequest(null, null, null, AgentType.MCP, null, null, null)));

            assertEquals(AgentType.CENTRIFUGO, agent.getType());
        }
    }

    @Nested
    @DisplayName("switchLlmSource — источник моделей агента")
    class SwitchLlmSource {

        @Test
        @DisplayName("PLATFORM → BYOK без CHAT-привязки разрешён, chatBinding не требуется")
        void platformToByokWithoutChatBinding() {
            agent.setLlmSource(LlmSource.PLATFORM);

            AgentResponse response = service.switchLlmSource(AGENT_ID, USER_ID, LlmSource.BYOK);

            assertEquals(LlmSource.BYOK, response.llmSource());
            assertEquals(LlmSource.BYOK, agent.getLlmSource());
            verify(agentRepository).save(agent);
        }

        @Test
        @DisplayName("BYOK → PLATFORM: привязки не удаляются, ответ несёт новый llmSource")
        void byokToPlatformKeepsBindings() {
            agent.setLlmSource(LlmSource.BYOK);

            AgentResponse response = service.switchLlmSource(AGENT_ID, USER_ID, LlmSource.PLATFORM);

            assertEquals(LlmSource.PLATFORM, response.llmSource());
            verify(agentLlmService).listForAgents(List.of(agent));
        }

        @Test
        @DisplayName("тот же источник — no-op без сохранения")
        void sameSourceIsNoop() {
            agent.setLlmSource(LlmSource.PLATFORM);

            service.switchLlmSource(AGENT_ID, USER_ID, LlmSource.PLATFORM);

            verify(agentRepository, never()).save(agent);
        }

        @Test
        @DisplayName("чужой агент — 403")
        void foreignAgentIsForbidden() {
            Agent foreign = Agent.builder()
                    .id(AGENT_ID).userId(UUID.randomUUID())
                    .keyId("Z3h5YWJjZGVl").keyHash("hash").build();
            when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.of(foreign));

            assertThrows(ForbiddenStatusException.class,
                    () -> service.switchLlmSource(AGENT_ID, USER_ID, LlmSource.BYOK));
            verify(agentRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("getAvailableTriggers — каталог триггеров по подключениям")
    class AvailableTriggers {

        private static final UUID TELEGRAM_ID = UUID.randomUUID();
        private static final UUID DYNAMIC_ID = UUID.randomUUID();

        private Connection telegram() {
            return Connection.builder().id(TELEGRAM_ID).connectorCode("telegram").fullCode("telegram_my_bot")
                    .userId(USER_ID).enabled(true).build();
        }

        private void staticConnector(Connection connection, String... names) {
            Map<String, TriggerSpec> specs = new java.util.LinkedHashMap<>();
            for (String name : names) {
                specs.put(name, new TriggerSpec("desc", List.of()));
            }
            when(connectorRepository.findById("telegram")).thenReturn(Optional.of(Connector.builder()
                    .code("telegram").definitionBinding(DefinitionBinding.STATIC).build()));
            TriggerProvider provider = () -> specs;
            when(connectorRegistry.findCapability("telegram", TriggerProvider.class))
                    .thenReturn(Optional.of(provider));
            when(connectionAccess.listUsable(AGENT_ID)).thenReturn(List.of(connection));
            when(connectorRegistry.findHandler("telegram")).thenReturn(Optional.empty());
        }

        @Test
        @DisplayName("ALLOW-триггеры видны с displayName, DENY скрыт")
        void listsAllowedTriggersPerConnection() {
            staticConnector(telegram(), "message_received", "button_pressed");
            when(accessEvaluator.evaluateAll(eq(AGENT_ID), eq(TELEGRAM_ID), eq(PolicyKind.TRIGGER), anyCollection()))
                    .thenReturn(Map.of(
                            "message_received", AccessDecision.allow(null),
                            "button_pressed", AccessDecision.deny("DENY")));

            List<AgentTriggerResponse> triggers = service.getAvailableTriggers(AGENT_ID);

            assertEquals(List.of(new AgentTriggerResponse(TELEGRAM_ID, "telegram", "telegram_my_bot",
                    "message_received", "telegram_my_bot.message_received")), triggers);
        }

        @Test
        @DisplayName("нет пригодных привязок — пустой каталог триггеров")
        void noUsableBindings() {
            when(connectionAccess.listUsable(AGENT_ID)).thenReturn(List.of());

            assertTrue(service.getAvailableTriggers(AGENT_ID).isEmpty());
        }

        @Test
        @DisplayName("DYNAMIC-триггеры берутся из connection_triggers")
        void dynamicTriggersComeFromConnectionTriggers() {
            Connection dynamic = Connection.builder().id(DYNAMIC_ID).connectorCode("mcp").fullCode("mcp_ctx")
                    .userId(USER_ID).enabled(true).build();
            when(connectionAccess.listUsable(AGENT_ID)).thenReturn(List.of(dynamic));
            when(connectorRepository.findById("mcp")).thenReturn(Optional.of(Connector.builder()
                    .code("mcp").definitionBinding(DefinitionBinding.DYNAMIC).build()));
            when(connectionTriggerRepository.findActiveByConnectionId(DYNAMIC_ID)).thenReturn(List.of(
                    ConnectionTrigger.builder().connectionId(DYNAMIC_ID).name("item_created").build()));
            when(connectorRegistry.findHandler("mcp")).thenReturn(Optional.empty());
            when(accessEvaluator.evaluateAll(eq(AGENT_ID), eq(DYNAMIC_ID), eq(PolicyKind.TRIGGER), anyCollection()))
                    .thenReturn(Map.of("item_created", AccessDecision.allow(null)));

            List<AgentTriggerResponse> triggers = service.getAvailableTriggers(AGENT_ID);

            assertEquals(1, triggers.size());
            assertEquals("item_created", triggers.get(0).name());
            assertEquals("mcp_ctx.item_created", triggers.get(0).displayName());
        }
    }

    @Nested
    @DisplayName("getAvailableTools — per-connection каталог")
    class AvailableTools {

        private static final UUID SSH_ID = UUID.randomUUID();

        private AgentToolResponse tool() {
            return new AgentToolResponse(SSH_ID, "ssh", "ssh_box", "run_command", "ssh__run_command",
                    "Runs a command", List.of("command"), null);
        }

        @Test
        @DisplayName("getAvailableTools отдаёт тулы из каталога привязок как есть")
        void delegatesToCatalog() {
            AgentToolResponse tool = tool();
            when(agentToolCatalogService.availableTools(AGENT_ID)).thenReturn(List.of(tool));

            assertEquals(List.of(tool), service.getAvailableTools(AGENT_ID));
        }

        @Test
        @DisplayName("getConfigById.tools совпадает с getAvailableTools")
        void configUsesCatalog() {
            AgentToolResponse tool = tool();
            when(agentToolCatalogService.availableTools(AGENT_ID)).thenReturn(List.of(tool));
            when(connectionAccess.listUsable(AGENT_ID)).thenReturn(List.of());

            var config = service.getConfigById(AGENT_ID);

            assertEquals(List.of(tool), config.tools());
            assertTrue(config.triggers().isEmpty());
        }
    }
}
