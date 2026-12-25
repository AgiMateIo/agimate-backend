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
import org.springframework.dao.DataIntegrityViolationException;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.AccessEffect;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.connectors.core.execution.ToolExecutionService;
import ru.agimate.controlapi.connectors.core.execution.ToolExecutionService.WaitOutcome;
import ru.agimate.controlapi.controller.agent.dto.ToolCallRequest;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.ExecutionKind;
import ru.agimate.controlapi.database.enums.ToolCallInitiator;
import ru.agimate.controlapi.service.AgentService;
import ru.agimate.controlapi.service.ConnectorService;
import ru.agimate.controlapi.service.dto.IToolCall;
import ru.agimate.controlapi.service.dto.ToolResult;
import ru.agimate.controlapi.service.tool.AgentToolCallService.CallOutcome;
import ru.agimate.controlapi.service.tool.ToolCallGate.Mode;
import ru.agimate.controlapi.service.tool.ToolCallGate.Resolved;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AgentToolCallService")
class AgentToolCallServiceTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();
    private static final String EXTERNAL_ID = "aB3xY9k2Q";

    @Mock
    private AgentService agentService;
    @Mock
    private ToolCallLogService toolCallLogService;
    @Mock
    private ConnectorService connectorService;
    @Mock
    private ToolExecutionService toolExecutionService;
    @Mock
    private ToolCallGate toolCallGate;

    @InjectMocks
    private AgentToolCallService service;

    private Agent agent;
    private Connection connection;
    private Connector connector;

    @BeforeEach
    void setUp() {
        agent = new Agent();
        agent.setId(AGENT_ID);
        agent.setUserId(USER_ID);
        when(agentService.findById(AGENT_ID)).thenReturn(agent);
        connection = Connection.builder()
                .id(CONNECTION_ID)
                .connectorCode("board")
                .fullCode("board_main")
                .userId(USER_ID)
                .enabled(true)
                .build();
        connector = Connector.builder().code("board").executionKind(ExecutionKind.BACKEND).build();
    }

    private static ToolCallRequest request(String name, Map<String, Object> input) {
        return ToolCallRequest.builder()
                .id(EXTERNAL_ID)
                .connectorCode("board")
                .connectionId(CONNECTION_ID.toString())
                .name(name)
                .input(input)
                .build();
    }

    private ToolCallLog log(String name, Map<String, Object> input, AccessEffect effect, LocalDateTime finishAt,
                            String connectorCode) {
        return ToolCallLog.builder()
                .agentId(AGENT_ID)
                .userId(USER_ID)
                .externalId(EXTERNAL_ID)
                .name(name)
                .input(input)
                .accessEffect(effect)
                .finishAt(finishAt)
                .connectorCode(connectorCode)
                .connectionId(CONNECTION_ID.toString())
                .build();
    }

    private void existingLog(ToolCallLog log) {
        when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID))
                .thenReturn(Optional.of(log));
    }

    private Resolved resolved(AccessDecision decision) {
        return new Resolved(agent, connection, connector, decision);
    }

    @Nested
    @DisplayName("идемпотентность — replay и конфликт")
    class Replay {

        @Test
        @DisplayName("завершённый вызов с тем же именем и входом → id, шлюз и доставка не трогаются")
        void finishedCallReplaysWithoutGate() {
            existingLog(log("get_tasks", Map.of(), AccessEffect.ALLOW, LocalDateTime.now(), "board"));

            assertEquals(EXTERNAL_ID, service.processAgentToolCall(AGENT_ID, request("get_tasks", Map.of())));
            verifyNoInteractions(toolCallGate);
            verifyNoInteractions(connectorService);
        }

        @Test
        @DisplayName("DENY-вызов при повторе → id без повторного исполнения")
        void deniedCallReplaysWithoutGate() {
            existingLog(log("get_tasks", Map.of(), AccessEffect.DENY, null, "board"));

            assertEquals(EXTERNAL_ID, service.processAgentToolCall(AGENT_ID, request("get_tasks", Map.of())));
            verifyNoInteractions(toolCallGate);
            verifyNoInteractions(connectorService);
        }

        @Test
        @DisplayName("незавершённый ALLOW перепроверяется по сохранённой строке и доставляется")
        void unfinishedAllowIsRevalidatedAndDispatched() {
            ToolCallLog stored = log("get_tasks", Map.of(), AccessEffect.ALLOW, null, "board");
            existingLog(stored);
            when(toolCallGate.evaluateStored(agent, stored, Mode.EXECUTE, ToolAudience.MODEL))
                    .thenReturn(resolved(AccessDecision.allow(null)));

            assertEquals(EXTERNAL_ID, service.processAgentToolCall(AGENT_ID, request("get_tasks", Map.of())));
            verify(connectorService).pushToConnector(stored);
            verify(toolCallLogService, never()).createLog(any(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("эксплойт: сохранённая строка с подменённым кодом коннектора не доставляется")
        void replayOfSpoofedStoredLogIsRefused() {
            ToolCallLog spoofed = log("list_agents", Map.of(), AccessEffect.ALLOW, null, "platform");
            existingLog(spoofed);
            when(toolCallGate.evaluateStored(agent, spoofed, Mode.EXECUTE, ToolAudience.MODEL))
                    .thenThrow(new BadRequestStatusException("Connection does not belong to connector 'platform'"));

            assertThrows(BadRequestStatusException.class,
                    () -> service.processAgentToolCall(AGENT_ID, request("list_agents", Map.of())));
            verifyNoInteractions(connectorService);
        }

        @Test
        @DisplayName("replay после отвязки или выключения: отказ шлюза, доставки нет")
        void replayAfterUnbindIsRefused() {
            ToolCallLog stored = log("get_tasks", Map.of(), AccessEffect.ALLOW, null, "board");
            existingLog(stored);
            when(toolCallGate.evaluateStored(agent, stored, Mode.EXECUTE, ToolAudience.MODEL))
                    .thenThrow(new ForbiddenStatusException("Connection is not available: disabled or not authorized"));

            assertThrows(ForbiddenStatusException.class,
                    () -> service.processAgentToolCall(AGENT_ID, request("get_tasks", Map.of())));
            verifyNoInteractions(connectorService);
        }

        @Test
        @DisplayName("политический отказ на replay незавершённого вызова → 403 без доставки")
        void replayDeniedByPolicyIsForbidden() {
            ToolCallLog stored = log("get_tasks", Map.of(), AccessEffect.ALLOW, null, "board");
            existingLog(stored);
            when(toolCallGate.evaluateStored(agent, stored, Mode.EXECUTE, ToolAudience.MODEL))
                    .thenReturn(resolved(AccessDecision.deny("Denied by policy")));

            assertThrows(ForbiddenStatusException.class,
                    () -> service.processAgentToolCall(AGENT_ID, request("get_tasks", Map.of())));
            verifyNoInteractions(connectorService);
        }

        @Test
        @DisplayName("другой вход под тем же id → конфликт")
        void differentInputConflicts() {
            existingLog(log("create_task", Map.of("title", "a"), AccessEffect.ALLOW, LocalDateTime.now(), "board"));

            assertThrows(ConflictStatusException.class,
                    () -> service.processAgentToolCall(AGENT_ID, request("create_task", Map.of("title", "b"))));
        }

        @Test
        @DisplayName("тот же вход, но другой тул → конфликт, а не чужой результат")
        void differentToolWithTheSameInputConflicts() {
            existingLog(log("get_tasks", Map.of(), AccessEffect.ALLOW, LocalDateTime.now(), "board"));

            assertThrows(ConflictStatusException.class,
                    () -> service.processAgentToolCall(AGENT_ID, request("current_datetime", Map.of())));
        }

        @Test
        @DisplayName("тот же id, имя и вход, но другое подключение → конфликт")
        void differentConnectionConflicts() {
            existingLog(log("get_tasks", Map.of(), AccessEffect.ALLOW, LocalDateTime.now(), "board"));
            ToolCallRequest otherConnection = ToolCallRequest.builder()
                    .id(EXTERNAL_ID)
                    .connectionId(UUID.randomUUID().toString())
                    .name("get_tasks")
                    .input(Map.of())
                    .build();

            assertThrows(ConflictStatusException.class,
                    () -> service.processAgentToolCall(AGENT_ID, otherConnection));
        }
    }

    @Nested
    @DisplayName("вызов по ключу агента")
    class AgentCall {

        @Test
        @DisplayName("шлюз допускает вызов → лог с подключением и доставка")
        void admittedCallIsLoggedAndPushed() {
            ToolCallRequest request = request("get_tasks", Map.of());
            when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID)).thenReturn(Optional.empty());
            when(toolCallGate.evaluate(agent, request, Mode.EXECUTE, ToolAudience.MODEL))
                    .thenReturn(resolved(AccessDecision.allow(null)));
            ToolCallLog saved = log("get_tasks", Map.of(), AccessEffect.ALLOW, null, "board");
            when(toolCallLogService.createLog(eq(agent), eq(connection), eq(request), any(), any(),
                    eq(AccessEffect.ALLOW), any(), eq(ToolCallInitiator.AGENT))).thenReturn(saved);

            assertEquals(EXTERNAL_ID, service.processAgentToolCall(AGENT_ID, request));

            verify(connectorService).pushToConnector(saved);
            ArgumentCaptor<IToolCall> call = ArgumentCaptor.forClass(IToolCall.class);
            verify(toolCallLogService).createLog(eq(agent), eq(connection), call.capture(), any(), any(),
                    eq(AccessEffect.ALLOW), any(), eq(ToolCallInitiator.AGENT));
            assertEquals("get_tasks", call.getValue().getName());
        }

        @Test
        @DisplayName("ошибки шлюза (400/404/403) пробрасываются, лог не пишется")
        void gateErrorsPropagateWithoutLog() {
            ToolCallRequest request = request("get_tasks", Map.of());
            when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID)).thenReturn(Optional.empty());
            when(toolCallGate.evaluate(agent, request, Mode.EXECUTE, ToolAudience.MODEL))
                    .thenThrow(new NotFoundStatusException("Tool 'get_tasks' is not available for this connection"));

            assertThrows(NotFoundStatusException.class, () -> service.processAgentToolCall(AGENT_ID, request));
            verify(toolCallLogService, never()).createLog(any(), any(), any(), any(), any(), any(), any(), any());
            verifyNoInteractions(connectorService);
        }

        @Test
        @DisplayName("ABAC-отказ → лог с DENY, 403, доставки нет")
        void deniedDecisionLogsAndForbids() {
            ToolCallRequest request = request("get_tasks", Map.of());
            when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID)).thenReturn(Optional.empty());
            when(toolCallGate.evaluate(agent, request, Mode.EXECUTE, ToolAudience.MODEL))
                    .thenReturn(resolved(AccessDecision.deny("Denied by policy")));
            when(toolCallLogService.createLog(eq(agent), eq(connection), eq(request), any(), any(),
                    eq(AccessEffect.DENY), eq("Denied by policy"), eq(ToolCallInitiator.AGENT)))
                    .thenReturn(log("get_tasks", Map.of(), AccessEffect.DENY, null, "board"));

            assertThrows(ForbiddenStatusException.class, () -> service.processAgentToolCall(AGENT_ID, request));
            verifyNoInteractions(connectorService);
        }

        @Test
        @DisplayName("гонка вставки: существующая строка классифицируется как replay/конфликт")
        void insertRaceFallsBackToExistingRow() {
            ToolCallRequest request = request("get_tasks", Map.of());
            when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID))
                    .thenReturn(Optional.empty())
                    .thenReturn(Optional.of(log("get_tasks", Map.of(), AccessEffect.ALLOW, LocalDateTime.now(), "board")));
            when(toolCallGate.evaluate(agent, request, Mode.EXECUTE, ToolAudience.MODEL))
                    .thenReturn(resolved(AccessDecision.allow(null)));
            when(toolCallLogService.createLog(any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenThrow(new DataIntegrityViolationException("duplicate"));

            assertEquals(EXTERNAL_ID, service.processAgentToolCall(AGENT_ID, request));
            verifyNoInteractions(connectorService);
        }

        @Test
        @DisplayName("каналы передают аудиторию ALL, воркер — MODEL")
        void audienceIsPassedThrough() {
            ToolCallRequest request = request("send_message", Map.of());
            when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID)).thenReturn(Optional.empty());
            when(toolCallGate.evaluate(agent, request, Mode.EXECUTE, ToolAudience.ALL))
                    .thenReturn(resolved(AccessDecision.deny("plain refusal")));
            when(toolCallLogService.createLog(any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(log("send_message", Map.of(), AccessEffect.DENY, null, "board"));

            assertThrows(ForbiddenStatusException.class,
                    () -> service.processToolCall(AGENT_ID, request, ToolAudience.ALL));
            verify(toolCallGate).evaluate(agent, request, Mode.EXECUTE, ToolAudience.ALL);
        }
    }

    @Nested
    @DisplayName("checkToolCall — только LOOPBACK")
    class LoopbackCheck {

        @Test
        @DisplayName("шлюз получает режим LOOPBACK_CHECK и аудиторию ALL; эффект возвращается")
        void checkUsesLoopbackMode() {
            ToolCallRequest request = request("read_file", Map.of());
            when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID)).thenReturn(Optional.empty());
            when(toolCallGate.evaluate(agent, request, Mode.LOOPBACK_CHECK, ToolAudience.ALL))
                    .thenReturn(resolved(AccessDecision.allow(null)));
            when(toolCallLogService.createLog(eq(agent), eq(connection), eq(request), any(), any(),
                    eq(AccessEffect.ALLOW), any(), eq(ToolCallInitiator.AGENT)))
                    .thenReturn(log("read_file", Map.of(), AccessEffect.ALLOW, null, "board"));

            assertEquals(AccessEffect.ALLOW, service.checkToolCall(AGENT_ID, request));
        }

        @Test
        @DisplayName("не-LOOPBACK коннектор отклоняется шлюзом — лог не пишется")
        void nonLoopbackIsRejected() {
            ToolCallRequest request = request("get_tasks", Map.of());
            when(toolCallLogService.findByExternalIdAndAgentId(EXTERNAL_ID, AGENT_ID)).thenReturn(Optional.empty());
            when(toolCallGate.evaluate(agent, request, Mode.LOOPBACK_CHECK, ToolAudience.ALL))
                    .thenThrow(new BadRequestStatusException("Only LOOPBACK connectors use /tool/check"));

            assertThrows(BadRequestStatusException.class, () -> service.checkToolCall(AGENT_ID, request));
            verify(toolCallLogService, never()).createLog(any(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("replay проверяет LOOPBACK-лог и пересчитывает решение, а не отдаёт сохранённый эффект")
        void replayRequiresLoopbackResultAndReevaluates() {
            ToolCallLog stored = log("read_file", Map.of(), AccessEffect.ALLOW, null, "claude-code");
            existingLog(stored);
            when(toolCallGate.evaluate(agent, request("read_file", Map.of()), Mode.LOOPBACK_CHECK, ToolAudience.ALL))
                    .thenReturn(resolved(AccessDecision.deny("Denied by policy")));

            assertEquals(AccessEffect.DENY, service.checkToolCall(AGENT_ID, request("read_file", Map.of())));
            verify(toolCallGate).requireLoopbackResult(agent, stored);
            verify(toolCallLogService, never()).createLog(any(), any(), any(), any(), any(), any(), any(), any());
        }
    }

    @Nested
    @DisplayName("вызов на месте — callAsAgent")
    class CallAsAgent {

        private final ToolCallRequest fresh = ToolCallRequest.builder()
                .id("generated")
                .connectionId(CONNECTION_ID.toString())
                .name("show")
                .input(Map.of())
                .build();

        @Test
        @DisplayName("результат в пределах ожидания — Completed; лог пишется с инициатором и аудиторией вызывающего")
        void completed() {
            when(toolCallGate.evaluate(eq(agent), any(ToolCallRequest.class), eq(Mode.EXECUTE), eq(ToolAudience.VIEW)))
                    .thenReturn(resolved(AccessDecision.allow(null)));
            ToolCallLog saved = log("show", Map.of(), AccessEffect.ALLOW, null, "board");
            when(toolCallLogService.createLog(eq(agent), eq(connection), any(), any(), any(),
                    eq(AccessEffect.ALLOW), any(), eq(ToolCallInitiator.VIEW))).thenReturn(saved);
            when(toolExecutionService.executeWithTimeout(saved, Duration.ofSeconds(5)))
                    .thenReturn(new WaitOutcome.Completed(new ToolResult("x", "board", "{}", null)));

            CallOutcome outcome = service.callAsAgent(AGENT_ID, CONNECTION_ID, "show", Map.of(),
                    Duration.ofSeconds(5), ToolCallInitiator.VIEW, ToolAudience.VIEW);

            assertInstanceOf(CallOutcome.Completed.class, outcome);
        }

        @Test
        @DisplayName("отказ правил — DENY-лог и Refused, тул не запускается")
        void refusedByPolicy() {
            when(toolCallGate.evaluate(eq(agent), any(ToolCallRequest.class), eq(Mode.EXECUTE), eq(ToolAudience.MODEL)))
                    .thenReturn(resolved(AccessDecision.deny("Denied by policy")));
            when(toolCallLogService.createLog(eq(agent), eq(connection), any(), any(), any(),
                    eq(AccessEffect.DENY), eq("Denied by policy"), eq(ToolCallInitiator.AGENT)))
                    .thenReturn(log("show", Map.of(), AccessEffect.DENY, null, "board"));

            CallOutcome outcome = service.callAsAgent(AGENT_ID, CONNECTION_ID, "show", Map.of(),
                    Duration.ofSeconds(5), ToolCallInitiator.AGENT, ToolAudience.MODEL);

            assertEquals(new CallOutcome.Refused("Denied by policy"), outcome);
            verifyNoInteractions(toolExecutionService);
        }

        @Test
        @DisplayName("гонка отвязки/выключения — Refused, лог не пишется")
        void refusedByGateRace() {
            when(toolCallGate.evaluate(eq(agent), any(ToolCallRequest.class), eq(Mode.EXECUTE), eq(ToolAudience.MODEL)))
                    .thenThrow(new ForbiddenStatusException("Connection is not available: disabled or not authorized"));

            CallOutcome outcome = service.callAsAgent(AGENT_ID, CONNECTION_ID, "show", Map.of(),
                    Duration.ofSeconds(5), ToolCallInitiator.AGENT, ToolAudience.MODEL);

            assertInstanceOf(CallOutcome.Refused.class, outcome);
            verify(toolCallLogService, never()).createLog(any(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("ожидание вышло — StillRunning с логом, по которому вызов можно отцепить")
        void stillRunning() {
            when(toolCallGate.evaluate(eq(agent), any(ToolCallRequest.class), eq(Mode.EXECUTE), eq(ToolAudience.MODEL)))
                    .thenReturn(resolved(AccessDecision.allow(null)));
            ToolCallLog saved = log("show", Map.of(), AccessEffect.ALLOW, null, "board");
            when(toolCallLogService.createLog(eq(agent), eq(connection), any(), any(), any(),
                    eq(AccessEffect.ALLOW), any(), eq(ToolCallInitiator.AGENT))).thenReturn(saved);
            when(toolExecutionService.executeWithTimeout(saved, Duration.ofSeconds(5)))
                    .thenReturn(new WaitOutcome.StillRunning());

            CallOutcome outcome = service.callAsAgent(AGENT_ID, CONNECTION_ID, "show", Map.of(),
                    Duration.ofSeconds(5), ToolCallInitiator.AGENT, ToolAudience.MODEL);

            assertEquals(new CallOutcome.StillRunning(saved), outcome);
        }
    }

    @Nested
    @DisplayName("saveToolResult — только LOOPBACK")
    class SaveResult {

        private final ru.agimate.controlapi.controller.agent.dto.AgentToolResultRequest result =
                new ru.agimate.controlapi.controller.agent.dto.AgentToolResultRequest(null, EXTERNAL_ID, "{}", null);

        @Test
        @DisplayName("LOOPBACK-лог: результат записывается")
        void loopbackResultSaved() {
            ToolCallLog stored = log("read_file", Map.of(), AccessEffect.ALLOW, null, "claude-code");
            when(toolCallLogService.findByExternalIdForAgent(EXTERNAL_ID, AGENT_ID)).thenReturn(stored);
            when(toolCallLogService.recordOutputByAgent(AGENT_ID, result)).thenReturn(stored);

            assertEquals(stored, service.saveToolResult(AGENT_ID, result));
            verify(toolCallGate).requireLoopbackResult(agent, stored);
        }

        @Test
        @DisplayName("не-LOOPBACK лог: отказ до записи результата")
        void nonLoopbackResultRefused() {
            ToolCallLog stored = log("get_tasks", Map.of(), AccessEffect.ALLOW, null, "board");
            when(toolCallLogService.findByExternalIdForAgent(EXTERNAL_ID, AGENT_ID)).thenReturn(stored);
            org.mockito.Mockito.doThrow(new BadRequestStatusException("Only LOOPBACK connectors use /tool/result"))
                    .when(toolCallGate).requireLoopbackResult(agent, stored);

            assertThrows(BadRequestStatusException.class, () -> service.saveToolResult(AGENT_ID, result));
            verify(toolCallLogService, never()).recordOutputByAgent(any(), any());
        }
    }
}
