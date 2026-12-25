package ru.agimate.controlapi.service.tool;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.AccessEffect;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.connectors.core.ToolRequirements;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.execution.ToolExecutionService;
import ru.agimate.controlapi.connectors.core.execution.ToolExecutionService.WaitOutcome;
import ru.agimate.controlapi.controller.agent.dto.ToolCallRequest;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.ConnectionAuthStatus;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.enums.ToolCallInitiator;
import ru.agimate.controlapi.database.repositories.AgentConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.service.AgentService;
import ru.agimate.controlapi.service.ConnectorService;
import ru.agimate.controlapi.service.dto.IToolCall;
import ru.agimate.controlapi.service.dto.ToolResult;
import ru.agimate.controlapi.service.tool.AgentToolCallService.CallOutcome;

import java.time.Duration;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AgentToolCallService")
class AgentToolCallServiceTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final String EXTERNAL_ID = "aB3xY9k2Q";

    @Mock
    private AgentService agentService;
    @Mock
    private AgentConnectionRepository agentConnectionRepository;
    @Mock
    private AgentToolCatalogService toolCatalogService;
    @Mock
    private ToolCallLogService toolCallLogService;
    @Mock
    private ConnectionAccessEvaluator accessEvaluator;
    @Mock
    private ConnectorService connectorService;
    @Mock
    private ToolExecutionService toolExecutionService;
    @Mock
    private ConnectionRepository connectionRepository;
    @Mock
    private ToolRequirements toolRequirements;

    @InjectMocks
    private AgentToolCallService service;

    private Agent agent;

    @BeforeEach
    void setUp() {
        agent = new Agent();
        agent.setId(AGENT_ID);
        agent.setUserId(USER_ID);
        when(agentService.findById(AGENT_ID)).thenReturn(agent);
    }

    private void existingLog(String name, Map<String, Object> input) {
        ToolCallLog log = ToolCallLog.builder()
                .agentId(AGENT_ID)
                .externalId(EXTERNAL_ID)
                .name(name)
                .input(input)
                .accessEffect(AccessEffect.ALLOW)
                .build();
        when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID))
                .thenReturn(Optional.of(log));
    }

    private static ToolCallRequest request(String name, Map<String, Object> input) {
        return ToolCallRequest.builder()
                .id(EXTERNAL_ID)
                .connectorCode("board")
                .connectionId(UUID.randomUUID().toString())
                .name(name)
                .input(input)
                .build();
    }

    @Nested
    @DisplayName("тот же вызов — replay")
    class SameCall {

        @Test
        @DisplayName("то же имя и тот же вход — replay, ABAC заново не считается")
        void sameNameAndInputReplays() {
            existingLog("get_tasks", Map.of());

            assertEquals(AccessEffect.ALLOW, service.checkToolCall(AGENT_ID, request("get_tasks", Map.of())));
        }
    }

    @Nested
    @DisplayName("другой вызов под тем же id — конфликт")
    class DifferentCall {

        @Test
        @DisplayName("другой вход — конфликт")
        void differentInputConflicts() {
            existingLog("create_task", Map.of("title", "a"));

            assertThrows(ConflictStatusException.class,
                    () -> service.checkToolCall(AGENT_ID, request("create_task", Map.of("title", "b"))));
        }

        @Test
        @DisplayName("тот же вход, но другой тул — конфликт, а не чужой результат")
        void differentToolWithTheSameInputConflicts() {
            // Both take no arguments, so the input alone cannot tell the two calls apart — the case
            // an id collision would otherwise resolve by handing over the wrong tool's result.
            existingLog("get_tasks", Map.of());

            assertThrows(ConflictStatusException.class,
                    () -> service.checkToolCall(AGENT_ID, request("current_datetime", Map.of())));
        }
    }
    @Nested
    @DisplayName("вызов на месте — callAsAgent")
    class CallAsAgent {

        private static final UUID CONNECTION_ID = UUID.randomUUID();
        private final ToolCallLog log = ToolCallLog.builder().agentId(AGENT_ID).externalId("x").build();

        private CallOutcome call() {
            return service.callAsAgent(AGENT_ID, "mcp", CONNECTION_ID, "show", Map.of(), Duration.ofSeconds(5),
                    ToolCallInitiator.VIEW);
        }

        private void decision(AccessDecision decision) {
            when(accessEvaluator.evaluate(eq(AGENT_ID), eq(CONNECTION_ID.toString()), any(), eq("show")))
                    .thenReturn(decision);
            when(toolCallLogService.createLog(any(), any(), any(), any(), any(), any(), eq(ToolCallInitiator.VIEW)))
                    .thenReturn(log);
        }

        @Test
        @DisplayName("отказ правил — Refused, тул не запускается")
        void refused() {
            decision(AccessDecision.deny("denied"));

            assertInstanceOf(CallOutcome.Refused.class, call());
            verify(toolExecutionService, never()).executeWithTimeout(any(), any());
        }

        @Test
        @DisplayName("результат в пределах ожидания — Completed; лог пишется с инициатором вызывающего")
        void completed() {
            decision(AccessDecision.allow(null));
            ToolResult result = new ToolResult("x", "mcp", "{}", null);
            when(toolExecutionService.executeWithTimeout(log, Duration.ofSeconds(5)))
                    .thenReturn(new WaitOutcome.Completed(result));

            assertEquals(new CallOutcome.Completed(result), call());
        }

        @Test
        @DisplayName("ожидание вышло — StillRunning с логом, по которому вызов можно отцепить")
        void stillRunning() {
            decision(AccessDecision.allow(null));
            when(toolExecutionService.executeWithTimeout(log, Duration.ofSeconds(5)))
                    .thenReturn(new WaitOutcome.StillRunning());

            assertEquals(new CallOutcome.StillRunning(log), call());
        }
    }

    @Nested
    @DisplayName("требование к коннектору на вызове")
    class RequiresConnector {

        private ToolCallRequest sshRequest(String toolName) {
            return ToolCallRequest.builder()
                    .id(EXTERNAL_ID)
                    .connectorCode("ssh")
                    .connectionId(UUID.randomUUID().toString())
                    .name(toolName)
                    .input(Map.of())
                    .build();
        }

        private void decision(AccessDecision decision, AccessEffect logged) {
            when(accessEvaluator.evaluate(eq(AGENT_ID), anyString(), eq(PolicyKind.TOOL), any()))
                    .thenReturn(decision);
            when(toolCallLogService.createLog(any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(ToolCallLog.builder().agentId(AGENT_ID).externalId(EXTERNAL_ID)
                            .accessEffect(logged).build());
        }

        @Test
        @DisplayName("без привязанного files вызов скрытого тула получает отказ")
        void deniedWithoutFiles() {
            decision(AccessDecision.allow(null), AccessEffect.DENY);
            when(toolRequirements.requiredConnector("ssh", "download_file")).thenReturn("files");
            when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID)).thenReturn(Set.of("ssh"));

            assertEquals(AccessEffect.DENY, service.checkToolCall(AGENT_ID, sshRequest("download_file")));
        }

        @Test
        @DisplayName("с привязкой files вызов проходит")
        void allowedWithFiles() {
            decision(AccessDecision.allow(null), AccessEffect.ALLOW);
            when(toolRequirements.requiredConnector("ssh", "download_file")).thenReturn("files");
            when(connectionRepository.findActiveBoundConnectorCodes(AGENT_ID))
                    .thenReturn(Set.of("ssh", "files"));

            assertEquals(AccessEffect.ALLOW, service.checkToolCall(AGENT_ID, sshRequest("download_file")));
        }

        @Test
        @DisplayName("тул без требования не зависит от привязок")
        void toolWithoutRequirementPasses() {
            decision(AccessDecision.allow(null), AccessEffect.ALLOW);

            assertEquals(AccessEffect.ALLOW, service.checkToolCall(AGENT_ID, sshRequest("run_command")));
        }
    }

    @Nested
    @DisplayName("вызов по ключу агента — валидация и нормализация")
    class AgentKeyCall {

        private final UUID CONNECTION_ID = UUID.randomUUID();
        private Connection connection;

        private ToolCallRequest request(String connectorCode, String connectionId, String name) {
            return ToolCallRequest.builder()
                    .id(EXTERNAL_ID)
                    .connectorCode(connectorCode)
                    .connectionId(connectionId)
                    .name(name)
                    .input(Map.of())
                    .build();
        }

        private void stubbedConnection() {
            connection = Connection.builder()
                    .id(CONNECTION_ID)
                    .connectorCode("board")
                    .fullCode("board_main")
                    .userId(USER_ID)
                    .enabled(true)
                    .build();
            when(connectionRepository.findByIdAndUserIdNotDeleted(CONNECTION_ID, USER_ID))
                    .thenReturn(Optional.of(connection));
        }

        private void stubbedBinding() {
            when(agentConnectionRepository.findActiveBinding(AGENT_ID, CONNECTION_ID))
                    .thenReturn(Optional.of(AgentConnection.builder()
                            .agentId(AGENT_ID).connectionId(CONNECTION_ID).build()));
        }

        private void stubbedTools(String... names) {
            Map<String, ConnectorToolSpec> tools = new LinkedHashMap<>();
            for (String name : names) {
                tools.put(name, new ConnectorToolSpec(name, null, null, null, null, null, null, null));
            }
            when(toolCatalogService.toolsForConnector(AGENT_ID, USER_ID, "board", CONNECTION_ID))
                    .thenReturn(tools);
        }

        private void stubbedDispatch() {
            when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID))
                    .thenReturn(Optional.empty());
            when(accessEvaluator.evaluate(AGENT_ID, CONNECTION_ID.toString(), PolicyKind.TOOL, "get_tasks"))
                    .thenReturn(AccessDecision.allow(null));
            when(toolCallLogService.createLog(any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(ToolCallLog.builder().agentId(AGENT_ID).externalId(EXTERNAL_ID)
                            .accessEffect(AccessEffect.ALLOW).build());
        }

        @Test
        @DisplayName("пустой connectionId → 400")
        void missingConnectionIdIsBadRequest() {
            assertThrows(BadRequestStatusException.class,
                    () -> service.processAgentToolCall(AGENT_ID, request(null, null, "get_tasks")));
            assertThrows(BadRequestStatusException.class,
                    () -> service.processAgentToolCall(AGENT_ID, request(null, " ", "get_tasks")));
        }

        @Test
        @DisplayName("невалидный UUID connectionId → 400, а не 500")
        void invalidUuidIsBadRequest() {
            assertThrows(BadRequestStatusException.class,
                    () -> service.processAgentToolCall(AGENT_ID, request(null, "not-a-uuid", "get_tasks")));
        }

        @Test
        @DisplayName("чужое или удалённое подключение → 404")
        void foreignConnectionIsNotFound() {
            when(connectionRepository.findByIdAndUserIdNotDeleted(CONNECTION_ID, USER_ID))
                    .thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class,
                    () -> service.processAgentToolCall(
                            AGENT_ID, request(null, CONNECTION_ID.toString(), "get_tasks")));
        }

        @Test
        @DisplayName("не привязанное к агенту подключение → 404, лог не пишется")
        void unboundConnectionIsNotFound() {
            stubbedConnection();
            when(agentConnectionRepository.findActiveBinding(AGENT_ID, CONNECTION_ID))
                    .thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class,
                    () -> service.processAgentToolCall(
                            AGENT_ID, request(null, CONNECTION_ID.toString(), "get_tasks")));
            verify(toolCallLogService, never()).createLog(any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("выключенное подключение → 403")
        void disabledConnectionIsForbidden() {
            stubbedConnection();
            stubbedBinding();
            connection.setEnabled(false);

            assertThrows(ForbiddenStatusException.class,
                    () -> service.processAgentToolCall(
                            AGENT_ID, request(null, CONNECTION_ID.toString(), "get_tasks")));
        }

        @Test
        @DisplayName("неавторизованное подключение → 403")
        void unauthorizedConnectionIsForbidden() {
            stubbedConnection();
            stubbedBinding();
            connection.setAuthStatus(ConnectionAuthStatus.AUTH_EXPIRED);

            assertThrows(ForbiddenStatusException.class,
                    () -> service.processAgentToolCall(
                            AGENT_ID, request(null, CONNECTION_ID.toString(), "get_tasks")));
        }

        @Test
        @DisplayName("connectorCode не совпадает с подключением → 400")
        void connectorCodeMismatchIsBadRequest() {
            stubbedConnection();

            assertThrows(BadRequestStatusException.class,
                    () -> service.processAgentToolCall(
                            AGENT_ID, request("platform", CONNECTION_ID.toString(), "get_tasks")));
        }

        @Test
        @DisplayName("имя не входит в тулы подключения → 404")
        void unknownToolIsNotFound() {
            stubbedConnection();
            stubbedBinding();
            stubbedTools("get_tasks");

            assertThrows(NotFoundStatusException.class,
                    () -> service.processAgentToolCall(
                            AGENT_ID, request(null, CONNECTION_ID.toString(), "drop_everything")));
            verify(toolCallLogService, never()).createLog(any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("connectorCode выводится из подключения и передаётся в вызов")
        void connectorCodeDerivedFromConnection() {
            stubbedConnection();
            stubbedBinding();
            stubbedTools("get_tasks");
            stubbedDispatch();

            String id = service.processAgentToolCall(
                    AGENT_ID, request(null, CONNECTION_ID.toString(), "get_tasks"));

            assertEquals(EXTERNAL_ID, id);
            ArgumentCaptor<IToolCall> captor = ArgumentCaptor.forClass(IToolCall.class);
            verify(toolCallLogService).createLog(any(), captor.capture(), any(), any(), any(), any(), any());
            assertEquals("board", captor.getValue().getConnectorCode());
            assertEquals(CONNECTION_ID.toString(), captor.getValue().getConnectionId());
        }

        @Test
        @DisplayName("совпадающий connectorCode проходит")
        void matchingConnectorCodePasses() {
            stubbedConnection();
            stubbedBinding();
            stubbedTools("get_tasks");
            stubbedDispatch();

            assertEquals(EXTERNAL_ID, service.processAgentToolCall(
                    AGENT_ID, request("board", CONNECTION_ID.toString(), "get_tasks")));
        }

        @Test
        @DisplayName("replay существующего id проходит мимо валидации подключения")
        void replayBypassesValidation() {
            existingLog("get_tasks", Map.of());

            assertEquals(EXTERNAL_ID, service.processAgentToolCall(
                    AGENT_ID, request("other", null, "get_tasks")));
            verify(connectionRepository, never()).findByIdAndUserIdNotDeleted(any(), any());
        }
    }
}
