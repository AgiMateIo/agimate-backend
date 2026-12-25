package ru.agimate.controlapi.service.tool;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.ConnectorEnvFactory;
import ru.agimate.controlapi.connectors.core.InternalConnectorHandler;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.enums.ConnectionAuthStatus;
import ru.agimate.controlapi.database.enums.DefinitionBinding;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.AgentConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectorRepository;
import ru.agimate.controlapi.controller.agent.dto.AgentToolResponse;

import java.util.Collection;
import java.util.LinkedHashMap;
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
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AgentToolCatalogService")
class AgentToolCatalogServiceTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();

    @Mock
    private AgentConnectionRepository agentConnectionRepository;
    @Mock
    private ConnectionRepository connectionRepository;
    @Mock
    private ConnectorRepository connectorRepository;
    @Mock
    private ToolDefinitionService toolDefinitionService;
    @Mock
    private ConnectionAccessEvaluator accessEvaluator;
    @Mock
    private ConnectorRegistry connectorRegistry;

    @InjectMocks
    private AgentToolCatalogService service;

    private Connection connection;
    private Connector connector;

    private static ConnectorToolSpec spec(String name, String requiresConnector) {
        Map<String, JsonSchema> properties = new LinkedHashMap<>();
        properties.put("text", JsonSchema.scalar("string", null));
        properties.put("when", JsonSchema.scalar("string", null));
        JsonSchema schema = JsonSchema.object(properties, List.of("text"), null);
        return new ConnectorToolSpec(name, null, "Describes " + name, schema, null, null, null, null,
                null, null, requiresConnector);
    }

    private static Map<String, AccessDecision> allowAll(Collection<String> names) {
        Map<String, AccessDecision> decisions = new LinkedHashMap<>();
        for (String name : names) {
            decisions.put(name, AccessDecision.allow(null));
        }
        return decisions;
    }

    private static AgentConnection binding(UUID connectionId) {
        return AgentConnection.builder().agentId(AGENT_ID).connectionId(connectionId).build();
    }

    private static Connection conn(UUID id, String code, String fullCode) {
        return Connection.builder()
                .id(id)
                .connectorCode(code)
                .fullCode(fullCode)
                .userId(USER_ID)
                .name(fullCode)
                .enabled(true)
                .build();
    }

    @Nested
    @DisplayName("toolsForConnector")
    class ToolsForConnector {

        @BeforeEach
        void setUp() {
            connection = conn(CONNECTION_ID, "mcp", "mcp_context7");
            connector = Connector.builder().code("mcp").definitionBinding(DefinitionBinding.DYNAMIC).build();
            when(connectorRepository.findById("mcp")).thenReturn(Optional.of(connector));
            when(connectionRepository.findByIdAndUserIdNotDeleted(CONNECTION_ID, USER_ID))
                    .thenReturn(Optional.of(connection));
            when(agentConnectionRepository.findActiveBinding(AGENT_ID, CONNECTION_ID))
                    .thenReturn(Optional.of(binding(CONNECTION_ID)));
            when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("mcp", "files"));
            when(toolDefinitionService.getTools(eq(connection), eq(ConnectorEnvFactory.listing(CONNECTION_ID)),
                    eq(ToolAudience.MODEL)))
                    .thenAnswer(inv -> {
                        Map<String, ConnectorToolSpec> tools = new LinkedHashMap<>();
                        tools.put("get_tasks", spec("get_tasks", null));
                        tools.put("upload_file", spec("upload_file", "files"));
                        tools.put("download_file", spec("download_file", "files"));
                        return tools;
                    });
            when(accessEvaluator.evaluateAll(eq(AGENT_ID), eq(CONNECTION_ID), eq(PolicyKind.TOOL),
                    anyCollection()))
                    .thenAnswer(inv -> allowAll(inv.getArgument(3)));
        }

        @Test
        @DisplayName("привязанное пригодное подключение — тулы с полными спеками")
        void returnsToolsOfBoundConnection() {
            Map<String, ConnectorToolSpec> tools = service.toolsForConnector(AGENT_ID, USER_ID, "mcp", CONNECTION_ID);

            assertEquals(List.of("get_tasks", "upload_file", "download_file"), List.copyOf(tools.keySet()));
        }

        @Test
        @DisplayName("DENY-политика скрывает тул")
        void denyHidesTool() {
            when(accessEvaluator.evaluateAll(eq(AGENT_ID), eq(CONNECTION_ID), eq(PolicyKind.TOOL),
                    anyCollection()))
                    .thenReturn(Map.of(
                            "get_tasks", AccessDecision.deny("DENY"),
                            "upload_file", AccessDecision.allow(null),
                            "download_file", AccessDecision.allow(null)));

            Map<String, ConnectorToolSpec> tools = service.toolsForConnector(AGENT_ID, USER_ID, "mcp", CONNECTION_ID);

            assertFalse(tools.containsKey("get_tasks"));
            assertTrue(tools.containsKey("upload_file"));
        }

        @Test
        @DisplayName("невыполненное требование коннектора скрывает тул")
        void requirementHidesTool() {
            when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("mcp"));

            Map<String, ConnectorToolSpec> tools = service.toolsForConnector(AGENT_ID, USER_ID, "mcp", CONNECTION_ID);

            assertTrue(tools.containsKey("get_tasks"));
            assertFalse(tools.containsKey("upload_file"));
        }

        @Test
        @DisplayName("не привязанное к агенту подключение — 404")
        void unboundIsNotFound() {
            when(agentConnectionRepository.findActiveBinding(AGENT_ID, CONNECTION_ID))
                    .thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class,
                    () -> service.toolsForConnector(AGENT_ID, USER_ID, "mcp", CONNECTION_ID));
        }

        @Test
        @DisplayName("чужое подключение — 404")
        void foreignConnectionIsNotFound() {
            when(connectionRepository.findByIdAndUserIdNotDeleted(CONNECTION_ID, USER_ID))
                    .thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class,
                    () -> service.toolsForConnector(AGENT_ID, USER_ID, "mcp", CONNECTION_ID));
        }

        @Test
        @DisplayName("выключенное или неавторизованное подключение — 403")
        void unusableIsForbidden() {
            connection.setEnabled(false);

            assertThrows(ForbiddenStatusException.class,
                    () -> service.toolsForConnector(AGENT_ID, USER_ID, "mcp", CONNECTION_ID));
        }

        @Test
        @DisplayName("код коннектора не совпадает с подключением — 400")
        void connectorCodeMismatchIsBadRequest() {
            when(connectorRepository.findById("telegram")).thenReturn(Optional.of(
                    Connector.builder().code("telegram").definitionBinding(DefinitionBinding.STATIC).build()));

            assertThrows(BadRequestStatusException.class,
                    () -> service.toolsForConnector(AGENT_ID, USER_ID, "telegram", CONNECTION_ID));
        }

        @Test
        @DisplayName("DYNAMIC без connectionId — 400")
        void dynamicWithoutConnectionId() {
            assertThrows(BadRequestStatusException.class,
                    () -> service.toolsForConnector(AGENT_ID, USER_ID, "mcp", null));
        }

        @Test
        @DisplayName("STATIC без connectionId: ровно одна привязка — тулы её")
        void staticWithoutConnectionIdSingleBinding() {
            UUID timeId = UUID.randomUUID();
            connector = Connector.builder().code("time").definitionBinding(DefinitionBinding.STATIC).build();
            Connection time = conn(timeId, "time", "time");
            when(connectorRepository.findById("time")).thenReturn(Optional.of(connector));
            when(connectionRepository.findActiveBoundToAgent(AGENT_ID)).thenReturn(List.of(time));
            when(agentConnectionRepository.findActiveBinding(AGENT_ID, timeId))
                    .thenReturn(Optional.of(binding(timeId)));
            when(toolDefinitionService.getTools(eq(time), eq(ConnectorEnvFactory.listing(timeId)),
                    eq(ToolAudience.MODEL))).thenReturn(Map.of("schedule", spec("schedule", null)));
            when(accessEvaluator.evaluateAll(eq(AGENT_ID), eq(timeId), eq(PolicyKind.TOOL), anyCollection()))
                    .thenAnswer(inv -> allowAll(inv.getArgument(3)));

            Map<String, ConnectorToolSpec> tools = service.toolsForConnector(AGENT_ID, USER_ID, "time", null);

            assertEquals(Set.of("schedule"), tools.keySet());
        }

        @Test
        @DisplayName("STATIC без connectionId: две привязки — 400, а не случайный выбор")
        void staticWithoutConnectionIdTwoBindings() {
            connector = Connector.builder().code("time").definitionBinding(DefinitionBinding.STATIC).build();
            when(connectorRepository.findById("time")).thenReturn(Optional.of(connector));
            when(connectionRepository.findActiveBoundToAgent(AGENT_ID)).thenReturn(List.of(
                    conn(UUID.randomUUID(), "time", "time_a"),
                    conn(UUID.randomUUID(), "time", "time_b")));

            assertThrows(BadRequestStatusException.class,
                    () -> service.toolsForConnector(AGENT_ID, USER_ID, "time", null));
        }

        @Test
        @DisplayName("STATIC без connectionId: нет привязок — 404")
        void staticWithoutConnectionIdNoBindings() {
            connector = Connector.builder().code("time").definitionBinding(DefinitionBinding.STATIC).build();
            when(connectorRepository.findById("time")).thenReturn(Optional.of(connector));
            when(connectionRepository.findActiveBoundToAgent(AGENT_ID)).thenReturn(List.of());

            assertThrows(NotFoundStatusException.class,
                    () -> service.toolsForConnector(AGENT_ID, USER_ID, "time", null));
        }

        @Test
        @DisplayName("неизвестный коннектор — 404, коннектор без тулов — 400")
        void unknownConnectorAndNoTools() {
            when(connectorRepository.findById("nope")).thenReturn(Optional.empty());
            when(connectorRepository.findById("channel")).thenReturn(Optional.of(
                    Connector.builder().code("channel").definitionBinding(null).build()));

            assertThrows(NotFoundStatusException.class,
                    () -> service.toolsForConnector(AGENT_ID, USER_ID, "nope", null));
            assertThrows(BadRequestStatusException.class,
                    () -> service.toolsForConnector(AGENT_ID, USER_ID, "channel", null));
        }
    }

    @Nested
    @DisplayName("availableTools")
    class AvailableTools {

        private Connection internal;
        private Connection external;
        private Map<String, ConnectorToolSpec> internalTools;
        private Map<String, ConnectorToolSpec> externalTools;

        @BeforeEach
        void setUp() {
            internal = conn(CONNECTION_ID, "time", "time");
            external = conn(UUID.randomUUID(), "mcp", "mcp_context7");
            internalTools = new LinkedHashMap<>();
            internalTools.put("schedule", spec("schedule", null));
            externalTools = new LinkedHashMap<>();
            externalTools.put("schedule", spec("schedule", null));
            externalTools.put("get_tasks", spec("get_tasks", null));

            when(agentConnectionRepository.findActiveByAgentId(AGENT_ID)).thenReturn(List.of(
                    binding(CONNECTION_ID), binding(external.getId())));
            when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("time", "mcp"));
            when(connectionRepository.findByIdInNotDeleted(List.of(CONNECTION_ID, external.getId())))
                    .thenReturn(List.of(internal, external));
            when(toolDefinitionService.getTools(eq(internal), eq(ConnectorEnvFactory.listing(CONNECTION_ID)),
                    eq(ToolAudience.MODEL))).thenReturn(internalTools);
            when(toolDefinitionService.getTools(eq(external), eq(ConnectorEnvFactory.listing(external.getId())),
                    eq(ToolAudience.MODEL))).thenReturn(externalTools);
            when(accessEvaluator.evaluateAll(eq(AGENT_ID), eq(CONNECTION_ID), eq(PolicyKind.TOOL), anyCollection()))
                    .thenAnswer(inv -> allowAll(inv.getArgument(3)));
            when(accessEvaluator.evaluateAll(eq(AGENT_ID), eq(external.getId()), eq(PolicyKind.TOOL),
                    anyCollection())).thenAnswer(inv -> allowAll(inv.getArgument(3)));

            InternalConnectorHandler internalHandler = mock(InternalConnectorHandler.class);
            when(connectorRegistry.findHandler("time")).thenReturn(Optional.of(internalHandler));
            when(connectorRegistry.findHandler("mcp")).thenReturn(Optional.empty());
        }

        @Test
        @DisplayName("тулы обоих подключений с описанием, параметрами и схемой")
        void enrichesToolsWithSchema() {
            List<AgentToolResponse> tools = service.availableTools(AGENT_ID);

            assertEquals(3, tools.size());
            AgentToolResponse time = tools.get(0);
            assertEquals(CONNECTION_ID, time.connectionId());
            assertEquals("time", time.connectorCode());
            assertEquals("time", time.fullCode());
            assertEquals("schedule", time.name());
            assertEquals("time.schedule", time.displayName());
            assertEquals("Describes schedule", time.description());
            assertEquals(List.of("text", "when"), time.params());
            assertEquals(List.of("text"), time.inputSchema().required());
        }

        @Test
        @DisplayName("внешний коннектор получает namespace fullCode, одинаковые имена различимы")
        void namespacesAndDuplicateDisplayNames() {
            externalTools.put("schedule", spec("schedule", null));

            List<AgentToolResponse> tools = service.availableTools(AGENT_ID);

            assertEquals(List.of("time.schedule", "mcp_context7.schedule", "mcp_context7.get_tasks"),
                    tools.stream().map(AgentToolResponse::displayName).toList());
        }

        @Test
        @DisplayName("одинаковый namespace — второй displayName получает суффикс _2")
        void sameNamespaceGetsSuffix() {
            UUID secondId = UUID.randomUUID();
            Connection second = conn(secondId, "time", "time");
            when(agentConnectionRepository.findActiveByAgentId(AGENT_ID)).thenReturn(List.of(
                    binding(CONNECTION_ID), binding(secondId)));
            when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("time"));
            when(connectionRepository.findByIdInNotDeleted(List.of(CONNECTION_ID, secondId)))
                    .thenReturn(List.of(internal, second));
            when(toolDefinitionService.getTools(eq(second), eq(ConnectorEnvFactory.listing(secondId)),
                    eq(ToolAudience.MODEL))).thenReturn(internalTools);
            when(accessEvaluator.evaluateAll(eq(AGENT_ID), eq(secondId), eq(PolicyKind.TOOL), anyCollection()))
                    .thenAnswer(inv -> allowAll(inv.getArgument(3)));

            List<AgentToolResponse> tools = service.availableTools(AGENT_ID);

            assertEquals(List.of("time.schedule", "time.schedule_2"),
                    tools.stream().map(AgentToolResponse::displayName).toList());
            assertEquals(List.of(CONNECTION_ID, secondId),
                    tools.stream().map(AgentToolResponse::connectionId).toList());
        }

        @Test
        @DisplayName("DENY-политика и требование коннектора скрывают тулы")
        void denyAndRequirementHide() {
            when(accessEvaluator.evaluateAll(eq(AGENT_ID), eq(CONNECTION_ID), eq(PolicyKind.TOOL), anyCollection()))
                    .thenReturn(Map.of("schedule", AccessDecision.deny("DENY")));
            externalTools.put("get_tasks", spec("get_tasks", "files"));

            List<AgentToolResponse> tools = service.availableTools(AGENT_ID);

            assertEquals(List.of("schedule"), tools.stream().map(AgentToolResponse::name).toList());
            assertEquals(external.getId(), tools.get(0).connectionId());
        }

        @Test
        @DisplayName("выключенное и неавторизованное подключения не попадают в каталог")
        void unusableConnectionsAreSkipped() {
            external.setAuthStatus(ConnectionAuthStatus.AUTH_EXPIRED);
            internal.setEnabled(false);

            assertTrue(service.availableTools(AGENT_ID).isEmpty());
        }

        @Test
        @DisplayName("нет привязок — пустой список")
        void noBindings() {
            when(agentConnectionRepository.findActiveByAgentId(AGENT_ID)).thenReturn(List.of());

            assertTrue(service.availableTools(AGENT_ID).isEmpty());
        }

        @Test
        @DisplayName("тул без схемы — params пуст, inputSchema null")
        void toolWithoutSchema() {
            internalTools.put("schedule", new ConnectorToolSpec("schedule", null, null, null, null, null,
                    null, null));

            AgentToolResponse tool = service.availableTools(AGENT_ID).get(0);

            assertTrue(tool.params().isEmpty());
            assertNull(tool.inputSchema());
        }
    }
}
