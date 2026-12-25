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
import ru.agimate.controlapi.connectors.core.ConnectorEnvFactory;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.controller.agent.dto.ToolCallRequest;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.ExecutionKind;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectorRepository;
import ru.agimate.controlapi.service.connection.AgentConnectionAccess;
import ru.agimate.controlapi.service.tool.ToolCallGate.Mode;
import ru.agimate.controlapi.service.tool.ToolCallGate.Resolved;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ToolCallGate — единый гейт исполнения тула")
class ToolCallGateTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();

    @Mock
    private AgentConnectionAccess connectionAccess;
    @Mock
    private ConnectionRepository connectionRepository;
    @Mock
    private ConnectorRepository connectorRepository;
    @Mock
    private ToolDefinitionService toolDefinitionService;
    @Mock
    private ConnectionAccessEvaluator accessEvaluator;

    @InjectMocks
    private ToolCallGate gate;

    private final Agent agent = Agent.builder().id(AGENT_ID).userId(USER_ID).build();
    private Connection connection;
    private Connector connector;

    @BeforeEach
    void setUp() {
        connection = Connection.builder().id(CONNECTION_ID).connectorCode("board").fullCode("board_main")
                .userId(USER_ID).enabled(true).build();
        connector = Connector.builder().code("board").executionKind(ExecutionKind.BACKEND).build();
        when(connectionAccess.requireAccessible(eq(AGENT_ID), eq(CONNECTION_ID), any()))
                .thenReturn(connection);
        when(connectorRepository.findById("board")).thenReturn(Optional.of(connector));
        when(toolDefinitionService.getTools(eq(connection), eq(ConnectorEnvFactory.listing(CONNECTION_ID)),
                any(ToolAudience.class))).thenReturn(tools("get_tasks", null));
        when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("board", "files"));
        when(accessEvaluator.evaluate(eq(AGENT_ID), eq(CONNECTION_ID), eq(PolicyKind.TOOL), anyString()))
                .thenReturn(AccessDecision.allow(null));
    }

    private static Map<String, ConnectorToolSpec> tools(String name, String requiresConnector) {
        Map<String, ConnectorToolSpec> tools = new LinkedHashMap<>();
        tools.put(name, new ConnectorToolSpec(name, null, "desc", JsonSchema.any(null), null, null, null, null,
                null, null, requiresConnector));
        return tools;
    }

    private static ToolCallRequest request(String connectionId, String connectorCode, String name,
                                           Map<String, Object> input) {
        return ToolCallRequest.builder()
                .id("call-1")
                .connectionId(connectionId)
                .connectorCode(connectorCode)
                .name(name)
                .input(input)
                .build();
    }

    @Test
    @DisplayName("пустой connectionId → 400, лестница не вызывается")
    void blankConnectionId() {
        assertThrows(BadRequestStatusException.class,
                () -> gate.evaluate(agent, request(null, null, "get_tasks", Map.of()), Mode.EXECUTE, ToolAudience.MODEL));
        assertThrows(BadRequestStatusException.class,
                () -> gate.evaluate(agent, request("  ", null, "get_tasks", Map.of()), Mode.EXECUTE, ToolAudience.MODEL));
        verifyNoInteractions(connectionAccess);
    }

    @Test
    @DisplayName("невалидный UUID connectionId → 400")
    void invalidConnectionId() {
        assertThrows(BadRequestStatusException.class, () -> gate.evaluate(agent,
                request("not-a-uuid", null, "get_tasks", Map.of()), Mode.EXECUTE, ToolAudience.MODEL));
        verifyNoInteractions(connectionAccess);
    }

    @Test
    @DisplayName("ошибки лестницы доступа (404/403/400) пробрасываются")
    void accessErrorsPropagate() {
        when(connectionAccess.requireAccessible(AGENT_ID, CONNECTION_ID, null))
                .thenThrow(new NotFoundStatusException("Connection not found: " + CONNECTION_ID));

        assertThrows(NotFoundStatusException.class, () -> gate.evaluate(agent,
                request(CONNECTION_ID.toString(), null, "get_tasks", Map.of()), Mode.EXECUTE, ToolAudience.MODEL));
    }

    @Test
    @DisplayName("допущенный вызов возвращает подключение, коннектор и решение")
    void admittedCallIsResolved() {
        Resolved resolved = gate.evaluate(agent,
                request(CONNECTION_ID.toString(), "board", "get_tasks", Map.of()),
                Mode.EXECUTE, ToolAudience.MODEL);

        assertEquals(connection, resolved.connection());
        assertEquals(connector, resolved.connector());
        assertTrue(resolved.decision().allowed());
    }

    @Test
    @DisplayName("запрошенный connectorCode передаётся в лестницу доступа")
    void requestedConnectorCodeGoesToAccess() {
        when(connectionAccess.requireAccessible(AGENT_ID, CONNECTION_ID, "platform"))
                .thenThrow(new BadRequestStatusException("Connection does not belong to connector 'platform'"));

        assertThrows(BadRequestStatusException.class, () -> gate.evaluate(agent,
                request(CONNECTION_ID.toString(), "platform", "get_tasks", Map.of()),
                Mode.EXECUTE, ToolAudience.MODEL));
    }

    @Nested
    @DisplayName("режим и LOOPBACK")
    class Modes {

        @Test
        @DisplayName("EXECUTE для LOOPBACK-коннектора → 400")
        void executeLoopbackIsBadRequest() {
            when(connectorRepository.findById("board")).thenReturn(Optional.of(
                    Connector.builder().code("board").executionKind(ExecutionKind.LOOPBACK).build()));

            assertThrows(BadRequestStatusException.class, () -> gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "any", Map.of()), Mode.EXECUTE, ToolAudience.MODEL));
        }

        @Test
        @DisplayName("LOOPBACK_CHECK для не-LOOPBACK коннектора → 400")
        void checkNonLoopbackIsBadRequest() {
            assertThrows(BadRequestStatusException.class, () -> gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "any", Map.of()), Mode.LOOPBACK_CHECK, ToolAudience.ALL));
        }

        @Test
        @DisplayName("LOOPBACK_CHECK для LOOPBACK-коннектора проходит без проверки членства")
        void checkLoopbackSkipsMembership() {
            when(connectorRepository.findById("board")).thenReturn(Optional.of(
                    Connector.builder().code("board").executionKind(ExecutionKind.LOOPBACK).build()));

            Resolved resolved = gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "any_name", Map.of()),
                    Mode.LOOPBACK_CHECK, ToolAudience.ALL);

            assertTrue(resolved.decision().allowed());
            verify(toolDefinitionService, never()).getTools(any(), any(), any());
        }
    }

    @Nested
    @DisplayName("членство, требование и ABAC")
    class Admission {

        @Test
        @DisplayName("тул не в наборе подключения для аудитории → 404")
        void unknownToolIsNotFound() {
            when(toolDefinitionService.getTools(eq(connection), any(), eq(ToolAudience.MODEL)))
                    .thenReturn(Map.of());

            assertThrows(NotFoundStatusException.class, () -> gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "get_tasks", Map.of()),
                    Mode.EXECUTE, ToolAudience.MODEL));
        }

        @Test
        @DisplayName("аудитория передаётся в выборку определений: VIEW-тул недоступен модели")
        void audienceReachesDefinitions() {
            when(toolDefinitionService.getTools(eq(connection), any(), eq(ToolAudience.MODEL)))
                    .thenReturn(Map.of());
            when(toolDefinitionService.getTools(eq(connection), any(), eq(ToolAudience.VIEW)))
                    .thenReturn(tools("show", null));

            assertThrows(NotFoundStatusException.class, () -> gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "show", Map.of()), Mode.EXECUTE, ToolAudience.MODEL));
            assertTrue(gate.evaluate(agent, request(CONNECTION_ID.toString(), null, "show", Map.of()),
                    Mode.EXECUTE, ToolAudience.VIEW).decision().allowed());
        }

        @Test
        @DisplayName("требование requiresConnector без привязки → DENY")
        void missingRequiredConnectorDenies() {
            when(toolDefinitionService.getTools(eq(connection), any(), any()))
                    .thenReturn(tools("download_file", "files"));
            when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("board"));

            Resolved resolved = gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "download_file", Map.of()),
                    Mode.EXECUTE, ToolAudience.MODEL);

            assertEquals(false, resolved.decision().allowed());
            assertTrue(resolved.decision().reason().contains("files"));
        }

        @Test
        @DisplayName("требование requiresConnector с привязкой → ALLOW")
        void presentRequiredConnectorAllows() {
            when(toolDefinitionService.getTools(eq(connection), any(), any()))
                    .thenReturn(tools("download_file", "files"));
            when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("board", "files"));

            assertTrue(gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "download_file", Map.of()),
                    Mode.EXECUTE, ToolAudience.MODEL).decision().allowed());
        }

        @Test
        @DisplayName("ABAC DENY возвращается как DENY-решение")
        void abacDenyIsReturned() {
            when(accessEvaluator.evaluate(AGENT_ID, CONNECTION_ID, PolicyKind.TOOL, "get_tasks"))
                    .thenReturn(AccessDecision.deny("Denied by policy"));

            assertEquals(false, gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "get_tasks", Map.of()),
                    Mode.EXECUTE, ToolAudience.MODEL).decision().allowed());
        }

        @Test
        @DisplayName("params_filter: неподходящие аргументы → DENY, подходящие → ALLOW")
        void paramsFilterIsApplied() {
            when(accessEvaluator.evaluate(AGENT_ID, CONNECTION_ID, PolicyKind.TOOL, "get_tasks"))
                    .thenReturn(AccessDecision.allow(null, Map.of("project", "alpha")));

            assertEquals(false, gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "get_tasks", Map.of("project", "beta")),
                    Mode.EXECUTE, ToolAudience.MODEL).decision().allowed());
            assertTrue(gate.evaluate(agent,
                    request(CONNECTION_ID.toString(), null, "get_tasks", Map.of("project", "alpha")),
                    Mode.EXECUTE, ToolAudience.MODEL).decision().allowed());
        }
    }

    @Nested
    @DisplayName("evaluateStored — допуск сохранённой строки")
    class Stored {

        private ToolCallLog stored(String name, String connectorCode) {
            return ToolCallLog.builder()
                    .agentId(AGENT_ID)
                    .userId(USER_ID)
                    .externalId("call-1")
                    .connectionId(CONNECTION_ID.toString())
                    .connectorCode(connectorCode)
                    .name(name)
                    .input(Map.of())
                    .build();
        }

        @Test
        @DisplayName("корректная строка проходит")
        void validStoredRowPasses() {
            Resolved resolved = gate.evaluateStored(agent, stored("get_tasks", "board"),
                    Mode.EXECUTE, ToolAudience.MODEL);

            assertTrue(resolved.decision().allowed());
        }

        @Test
        @DisplayName("строка с чужим username/агентом → 403")
        void foreignOwnerIsForbidden() {
            ToolCallLog log = stored("get_tasks", "board");
            log.setUserId(UUID.randomUUID());

            assertThrows(ForbiddenStatusException.class,
                    () -> gate.evaluateStored(agent, log, Mode.EXECUTE, ToolAudience.MODEL));
        }

        @Test
        @DisplayName("строка с подменённым кодом коннектора отвергается лестницей")
        void spoofedConnectorCodeIsRejected() {
            when(connectionAccess.requireAccessible(AGENT_ID, CONNECTION_ID, "platform"))
                    .thenThrow(new BadRequestStatusException("Connection does not belong to connector 'platform'"));

            assertThrows(BadRequestStatusException.class, () -> gate.evaluateStored(agent,
                    stored("list_agents", "platform"), Mode.EXECUTE, ToolAudience.MODEL));
            verifyNoInteractions(accessEvaluator);
        }
    }

    @Nested
    @DisplayName("requireLoopbackResult")
    class LoopbackResult {

        private ToolCallLog stored(String connectorCode) {
            return ToolCallLog.builder()
                    .agentId(AGENT_ID)
                    .userId(USER_ID)
                    .externalId("call-1")
                    .connectionId(CONNECTION_ID.toString())
                    .connectorCode(connectorCode)
                    .name("read_file")
                    .build();
        }

        @Test
        @DisplayName("LOOPBACK-коннектор привязанного пригодного подключения проходит")
        void loopbackPasses() {
            when(connectionAccess.requireAccessible(AGENT_ID, CONNECTION_ID, "board")).thenReturn(connection);
            when(connectorRepository.findById("board")).thenReturn(Optional.of(
                    Connector.builder().code("board").executionKind(ExecutionKind.LOOPBACK).build()));

            gate.requireLoopbackResult(agent, stored("board"));
        }

        @Test
        @DisplayName("не-LOOPBACK коннектор → 400")
        void nonLoopbackIsBadRequest() {
            when(connectionAccess.requireAccessible(AGENT_ID, CONNECTION_ID, "board")).thenReturn(connection);

            assertThrows(BadRequestStatusException.class, () -> gate.requireLoopbackResult(agent, stored("board")));
        }

        @Test
        @DisplayName("код лога не совпадает с подключением → 400 лестницы доступа")
        void mismatchingCodeIsBadRequest() {
            when(connectionAccess.requireAccessible(AGENT_ID, CONNECTION_ID, "platform"))
                    .thenThrow(new BadRequestStatusException("Connection does not belong to connector 'platform'"));

            assertThrows(BadRequestStatusException.class,
                    () -> gate.requireLoopbackResult(agent, stored("platform")));
        }

        @Test
        @DisplayName("отвязанное или удалённое подключение → 404")
        void missingConnectionIsNotFound() {
            when(connectionAccess.requireAccessible(AGENT_ID, CONNECTION_ID, "board"))
                    .thenThrow(new NotFoundStatusException("Connection not found: " + CONNECTION_ID));

            assertThrows(NotFoundStatusException.class, () -> gate.requireLoopbackResult(agent, stored("board")));
        }

        @Test
        @DisplayName("выключенное подключение → 403")
        void disabledConnectionIsForbidden() {
            when(connectionAccess.requireAccessible(AGENT_ID, CONNECTION_ID, "board"))
                    .thenThrow(new ForbiddenStatusException("Connection is not available: disabled or not authorized"));

            assertThrows(ForbiddenStatusException.class, () -> gate.requireLoopbackResult(agent, stored("board")));
        }
    }
}
