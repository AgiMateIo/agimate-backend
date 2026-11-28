package ru.agimate.controlapi.service.runcontext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import ru.agimate.controlapi.connectors.core.ConnectorEnvFactory;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.controller.agent.dto.AgentSkillWithConnectorsResponse;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentSkill;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.enums.DefinitionBinding;
import ru.agimate.controlapi.database.enums.Disclosure;
import ru.agimate.controlapi.database.repositories.AgentRepository;
import ru.agimate.controlapi.database.repositories.AgentRunRepository;
import ru.agimate.controlapi.database.repositories.AgentSessionRepository;
import ru.agimate.controlapi.database.repositories.AgentSkillRepository;
import ru.agimate.controlapi.database.repositories.ChannelRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectorRepository;
import ru.agimate.controlapi.database.repositories.SkillRepository;
import ru.agimate.controlapi.service.AgentSkillService;
import ru.agimate.controlapi.service.channel.handler.ChannelHandlerRegistry;
import ru.agimate.controlapi.service.tool.ToolDefinitionService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("RunCatalog — требование тула к привязке коннектора")
class RunCatalogToolVisibilityTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID SKILL_ID = UUID.randomUUID();
    private static final UUID SSH_ID = UUID.randomUUID();

    @Mock
    private AgentRunRepository agentRunRepository;
    @Mock
    private AgentSessionRepository agentSessionRepository;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private AgentSkillRepository agentSkillRepository;
    @Mock
    private AgentSkillService agentSkillService;
    @Mock
    private SkillRepository skillRepository;
    @Mock
    private ConnectionRepository connectionRepository;
    @Mock
    private ConnectorRepository connectorRepository;
    @Mock
    private ToolDefinitionService toolDefinitionService;
    @Mock
    private ConnectorRegistry connectorRegistry;
    @Mock
    private ConnectorEnvFactory envFactory;
    @Mock
    private ChannelRepository channelRepository;
    @Mock
    private ChannelHandlerRegistry channelHandlerRegistry;

    @InjectMocks
    private RunCatalog catalog;

    private final Connection ssh = Connection.builder()
            .id(SSH_ID)
            .connectorCode("ssh")
            .fullCode("ssh_box")
            .userId(USER_ID)
            .enabled(true)
            .build();

    @BeforeEach
    void setUp() {
        when(agentRepository.findById(AGENT_ID))
                .thenReturn(Optional.of(Agent.builder().id(AGENT_ID).userId(USER_ID).enabled(true).build()));
        when(agentSkillService.gate(AGENT_ID))
                .thenReturn(new AgentSkillService.SkillGate(Map.of(SKILL_ID, Set.of(SSH_ID)), List.of()));
        when(agentSkillRepository.findByAgentId(AGENT_ID))
                .thenReturn(List.of(AgentSkill.builder().skillId(SKILL_ID).build()));
        when(agentSkillService.resolveSkills(any())).thenReturn(Map.of(
                SKILL_ID, new AgentSkillWithConnectorsResponse(SKILL_ID, "ssh", "d", List.of("ssh"),
                        Disclosure.LAZY)));
        when(connectionRepository.findActiveBoundToAgent(AGENT_ID)).thenReturn(List.of(ssh));
        when(connectorRepository.findById("ssh")).thenReturn(Optional.of(Connector.builder()
                .code("ssh")
                .definitionBinding(DefinitionBinding.STATIC)
                .build()));
        Map<String, ConnectorToolSpec> tools = new LinkedHashMap<>();
        tools.put("run_command", spec("run_command", null));
        tools.put("download_file", spec("download_file", "files"));
        when(toolDefinitionService.getTools(ssh, ConnectorEnvFactory.listing(SSH_ID), ToolAudience.MODEL))
                .thenReturn(tools);
        when(connectorRegistry.findHandler(any())).thenReturn(Optional.empty());
        when(connectorRegistry.findCapability(any(), any())).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("без привязки files тул с требованием не попадает в каталог")
    void hiddenWithoutFiles() {
        when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("ssh"));

        List<String> names = catalog.forAgent(AGENT_ID).tools().stream().map(RunTool::llmName).toList();

        assertTrue(names.contains("ssh_box__run_command"));
        assertFalse(names.contains("ssh_box__download_file"));
    }

    @Test
    @DisplayName("с привязкой files тул попадает в каталог")
    void visibleWithFiles() {
        when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("ssh", "files"));

        List<String> names = catalog.forAgent(AGENT_ID).tools().stream().map(RunTool::llmName).toList();

        assertTrue(names.contains("ssh_box__download_file"));
    }

    private static ConnectorToolSpec spec(String name, String requiresConnector) {
        return new ConnectorToolSpec(name, null, null, JsonSchema.any(null), null, null, null, null,
                null, null, requiresConnector);
    }
}
