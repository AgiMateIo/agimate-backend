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
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.ValidationErrorStatusException;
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
import ru.agimate.controlapi.database.repositories.AgentConnectionRepository;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
    private AgentConnectionRepository agentConnectionRepository;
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
            // The agent's language is the caller's (EN): the team skill is looked up in it.
            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "agents", ContentLanguage.EN))
                    .thenReturn(Optional.of(Skill.builder().id(agentsSkillId).name("agents").build()));
        }

        private AgentCreateCommand command(UUID team, List<UUID> skillIds) {
            return new AgentCreateCommand("agent", null, null, AgentType.GENERIC, null, null, team, skillIds, null,
                    ContentLanguage.EN);
        }

        @Test
        @DisplayName("созданный в команде получает навык agents вместе с навыками мастера")
        void teamAgentGetsAgentsSkill() {
            service.create(USER_ID, command(teamId, List.of(otherSkillId)));

            verify(agentSkillService).create(AGENT_ID, otherSkillId, USER_ID);
            verify(agentSkillService).create(AGENT_ID, agentsSkillId, USER_ID);
        }

        @Test
        @DisplayName("мастер уже выбрал agents — второй раз не привязывается")
        void noDuplicateWhenChosen() {
            service.create(USER_ID, command(teamId, List.of(agentsSkillId)));

            verify(agentSkillService, times(1)).create(any(), any(), any());
            verify(agentSkillService).create(AGENT_ID, agentsSkillId, USER_ID);
        }

        @Test
        @DisplayName("без команды навык не привязывается; без сида — создание не падает")
        void withoutTeamOrSeed() {
            service.create(USER_ID, command(null, null));
            verify(agentSkillService, never()).create(any(), any(), any());

            when(skillRepository.findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, "agents", ContentLanguage.EN))
                    .thenReturn(Optional.empty());
            service.create(USER_ID, command(teamId, null));
            verify(agentSkillService, never()).create(any(), any(), any());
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
            when(connectionRepository.findByIdNotDeleted(TELEGRAM_ID)).thenReturn(Optional.of(connection));
            when(connectorRegistry.findHandler("telegram")).thenReturn(Optional.empty());
        }

        @Test
        @DisplayName("ALLOW-триггеры видны с displayName, DENY скрыт")
        void listsAllowedTriggersPerConnection() {
            when(agentConnectionRepository.findActiveByAgentId(AGENT_ID)).thenReturn(List.of(
                    AgentConnection.builder().agentId(AGENT_ID).connectionId(TELEGRAM_ID).build()));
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
        @DisplayName("выключенное подключение не попадает в каталог триггеров")
        void disabledConnectionIsSkipped() {
            Connection disabled = telegram();
            disabled.setEnabled(false);
            when(agentConnectionRepository.findActiveByAgentId(AGENT_ID)).thenReturn(List.of(
                    AgentConnection.builder().agentId(AGENT_ID).connectionId(TELEGRAM_ID).build()));
            staticConnector(disabled, "message_received");

            assertTrue(service.getAvailableTriggers(AGENT_ID).isEmpty());
        }

        @Test
        @DisplayName("DYNAMIC-триггеры берутся из connection_triggers")
        void dynamicTriggersComeFromConnectionTriggers() {
            Connection dynamic = Connection.builder().id(DYNAMIC_ID).connectorCode("mcp").fullCode("mcp_ctx")
                    .userId(USER_ID).enabled(true).build();
            when(agentConnectionRepository.findActiveByAgentId(AGENT_ID)).thenReturn(List.of(
                    AgentConnection.builder().agentId(AGENT_ID).connectionId(DYNAMIC_ID).build()));
            when(connectionRepository.findByIdNotDeleted(DYNAMIC_ID)).thenReturn(Optional.of(dynamic));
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
            return new AgentToolResponse(SSH_ID, "ssh", "ssh_box", "run_command", "ssh.run_command",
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
            when(agentConnectionRepository.findActiveByAgentId(AGENT_ID)).thenReturn(List.of());

            var config = service.getConfigById(AGENT_ID);

            assertEquals(List.of(tool), config.tools());
            assertTrue(config.triggers().isEmpty());
        }
    }
}
