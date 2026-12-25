package ru.agimate.controlapi.service.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.abac.AccessEffect;
import ru.agimate.controlapi.controller.agent.dto.ToolCallRequest;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentRun;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.ToolCallInitiator;
import ru.agimate.controlapi.database.repositories.AgentRunRepository;
import ru.agimate.controlapi.database.repositories.AgentSessionRepository;
import ru.agimate.controlapi.database.repositories.ToolCallLogRepository;
import ru.agimate.controlapi.service.dto.ToolResult;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ToolCallLogService")
class ToolCallLogServiceTest {

    private static final UUID LOG_ID = UUID.randomUUID();

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();

    @Mock
    private ToolCallLogRepository toolCallLogRepository;
    @Mock
    private AgentRunRepository agentRunRepository;
    @Mock
    private AgentSessionRepository agentSessionRepository;

    @InjectMocks
    private ToolCallLogService service;

    @Nested
    @DisplayName("claimDispatch")
    class ClaimDispatch {

        @Test
        @DisplayName("один now для dispatchAt/updatedAt, дедлайн = now + таймаут")
        void claimUsesSingleTimestampAndDeadline() {
            when(toolCallLogRepository.claimDispatch(eq(LOG_ID), any(), any())).thenReturn(1);

            assertTrue(service.claimDispatch(LOG_ID, Duration.ofSeconds(120)));

            var now = ArgumentCaptor.forClass(LocalDateTime.class);
            var deadline = ArgumentCaptor.forClass(LocalDateTime.class);
            verify(toolCallLogRepository).claimDispatch(eq(LOG_ID), now.capture(), deadline.capture());
            assertEquals(now.getValue().plusSeconds(120), deadline.getValue());
        }

        @Test
        @DisplayName("обновлённая строка — claim выигран")
        void wonClaimReturnsTrue() {
            when(toolCallLogRepository.claimDispatch(eq(LOG_ID), any(), any())).thenReturn(1);

            assertTrue(service.claimDispatch(LOG_ID, Duration.ofSeconds(120)));
        }

        @Test
        @DisplayName("строка уже захвачена — claim проигран")
        void lostClaimReturnsFalse() {
            when(toolCallLogRepository.claimDispatch(eq(LOG_ID), any(), any())).thenReturn(0);

            assertFalse(service.claimDispatch(LOG_ID, Duration.ofSeconds(120)));
        }
    }

    @Nested
    @DisplayName("isUnfinished")
    class IsUnfinished {

        @Test
        @DisplayName("незавершённая строка — true")
        void unfinishedRow() {
            when(toolCallLogRepository.existsByIdAndFinishAtIsNull(LOG_ID)).thenReturn(true);

            assertTrue(service.isUnfinished(LOG_ID));
        }

        @Test
        @DisplayName("завершённая строка — false")
        void finishedRow() {
            when(toolCallLogRepository.existsByIdAndFinishAtIsNull(LOG_ID)).thenReturn(false);

            assertFalse(service.isUnfinished(LOG_ID));
        }
    }

    @Nested
    @DisplayName("finishNonReplayable")
    class FinishNonReplayable {

        @Test
        @DisplayName("один now для finishAt/updatedAt, output и error — из результата")
        void finishUsesSingleTimestampAndResult() {
            var result = new ToolResult("ext-1", "ssh", "stdout", "boom");
            when(toolCallLogRepository.finishNonReplayable(eq(LOG_ID), any(), eq("stdout"), eq("boom")))
                    .thenReturn(1);

            assertTrue(service.finishNonReplayable(LOG_ID, result));

            var now = ArgumentCaptor.forClass(LocalDateTime.class);
            verify(toolCallLogRepository)
                    .finishNonReplayable(eq(LOG_ID), now.capture(), eq("stdout"), eq("boom"));
            LocalDateTime captured = now.getValue();
            assertTrue(captured.isAfter(LocalDateTime.now().minusMinutes(1)));
        }

        @Test
        @DisplayName("ошибка finalize-ится с null output")
        void errorResultWritesNullOutput() {
            var result = new ToolResult("ext-1", "ssh", null, "boom");
            when(toolCallLogRepository.finishNonReplayable(eq(LOG_ID), any(), isNull(), eq("boom")))
                    .thenReturn(1);

            assertTrue(service.finishNonReplayable(LOG_ID, result));

            verify(toolCallLogRepository).finishNonReplayable(eq(LOG_ID), any(), isNull(), eq("boom"));
        }

        @Test
        @DisplayName("строка уже завершена — CAS проигран, false")
        void lostCasReturnsFalse() {
            when(toolCallLogRepository.finishNonReplayable(eq(LOG_ID), any(), any(), any())).thenReturn(0);

            assertFalse(service.finishNonReplayable(
                    LOG_ID, new ToolResult("ext-1", "ssh", "stdout", null)));
        }
    }

    @Nested
    @DisplayName("findRecoverableDispatches")
    class FindRecoverableDispatches {

        @Test
        @DisplayName("берёт первую страницу размером с пачку")
        void firstBatchPage() {
            var page = PageRequest.of(0, 100);
            when(toolCallLogRepository.findRecoverableDispatches(any(), eq(page))).thenReturn(List.of());

            assertTrue(service.findRecoverableDispatches(LocalDateTime.of(2026, 11, 18, 12, 0), 100).isEmpty());

            var captured = ArgumentCaptor.forClass(Pageable.class);
            verify(toolCallLogRepository).findRecoverableDispatches(any(), captured.capture());
            assertEquals(page, captured.getValue());
            assertTrue(captured.getValue().getSort().isUnsorted());
        }
    }

    @Nested
    @DisplayName("createLog — контекст вызова из подключения и принадлежность рана/сессии")
    class CreateLog {

        private final Agent agent = Agent.builder().id(AGENT_ID).userId(USER_ID).build();
        private final Connection connection = Connection.builder()
                .id(CONNECTION_ID).connectorCode("board").build();
        private final ToolCallRequest call = ToolCallRequest.builder()
                .id("call-1").connectionId(CONNECTION_ID.toString()).connectorCode("platform")
                .name("get_tasks").input(Map.of()).build();

        private ToolCallLog saved;

        private ToolCallLog create(String sessionId, String runId) {
            org.mockito.Mockito.lenient().when(toolCallLogRepository.save(any()))
                    .thenAnswer(inv -> inv.getArgument(0));
            return service.createLog(agent, connection, call, sessionId, runId,
                    AccessEffect.ALLOW, null, ToolCallInitiator.AGENT);
        }

        @Test
        @DisplayName("код и connectionId всегда из подключения, а не из запроса")
        void connectorCodeFromConnection() {
            saved = create(null, null);

            assertEquals("board", saved.getConnectorCode());
            assertEquals(CONNECTION_ID.toString(), saved.getConnectionId());
        }

        @Test
        @DisplayName("свой ран без сессии — сессия выводится из рана")
        void ownRunDerivesSession() {
            UUID runId = UUID.randomUUID();
            UUID sessionId = UUID.randomUUID();
            when(agentRunRepository.findByIdAndAgentId(runId, AGENT_ID))
                    .thenReturn(Optional.of(AgentRun.builder().id(runId).sessionId(sessionId).build()));

            saved = create(null, runId.toString());

            assertEquals(runId, saved.getRunId());
            assertEquals(sessionId.toString(), saved.getAgentSessionId());
        }

        @Test
        @DisplayName("свой ран + совпадающая сессия — сохраняются")
        void ownRunAndMatchingSession() {
            UUID runId = UUID.randomUUID();
            UUID sessionId = UUID.randomUUID();
            when(agentRunRepository.findByIdAndAgentId(runId, AGENT_ID))
                    .thenReturn(Optional.of(AgentRun.builder().id(runId).sessionId(sessionId).build()));

            saved = create(sessionId.toString(), runId.toString());

            assertEquals(runId, saved.getRunId());
            assertEquals(sessionId.toString(), saved.getAgentSessionId());
        }

        @Test
        @DisplayName("свой ран + чужая сессия → 400, строка не пишется")
        void sessionMismatchWithRun() {
            UUID runId = UUID.randomUUID();
            when(agentRunRepository.findByIdAndAgentId(runId, AGENT_ID))
                    .thenReturn(Optional.of(AgentRun.builder().id(runId).sessionId(UUID.randomUUID()).build()));

            assertThrows(BadRequestStatusException.class,
                    () -> create(UUID.randomUUID().toString(), runId.toString()));
            verify(toolCallLogRepository, never()).save(any());
        }

        @Test
        @DisplayName("чужой или несуществующий ран → 404, строка не пишется")
        void foreignOrMissingRun() {
            UUID runId = UUID.randomUUID();
            when(agentRunRepository.findByIdAndAgentId(runId, AGENT_ID)).thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class, () -> create(null, runId.toString()));
            verify(toolCallLogRepository, never()).save(any());
        }

        @Test
        @DisplayName("своя сессия без рана — сохраняется, run_id null")
        void ownSessionWithoutRun() {
            UUID sessionId = UUID.randomUUID();
            when(agentSessionRepository.existsByIdAndAgentId(sessionId, AGENT_ID)).thenReturn(true);

            saved = create(sessionId.toString(), null);

            assertNull(saved.getRunId());
            assertEquals(sessionId.toString(), saved.getAgentSessionId());
        }

        @Test
        @DisplayName("чужая или несуществующая сессия → 404, строка не пишется")
        void foreignOrMissingSession() {
            UUID sessionId = UUID.randomUUID();
            when(agentSessionRepository.existsByIdAndAgentId(sessionId, AGENT_ID)).thenReturn(false);

            assertThrows(NotFoundStatusException.class, () -> create(sessionId.toString(), null));
            verify(toolCallLogRepository, never()).save(any());
        }

        @Test
        @DisplayName("битые UUID тихо игнорируются — вызов вне рана и сессии")
        void malformedIdsAreIgnored() {
            saved = create("not-a-uuid", "also-not-a-uuid");

            assertNull(saved.getRunId());
            assertNull(saved.getAgentSessionId());
        }

        @Test
        @DisplayName("ни рана, ни сессии (MCP, канал, view) — оба поля null")
        void noContextPasses() {
            saved = create(null, null);

            assertNull(saved.getRunId());
            assertNull(saved.getAgentSessionId());
        }
    }
}
