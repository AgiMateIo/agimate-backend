package ru.agimate.controlapi.grpc.service;

import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.agentworker.GetTurnResponse;
import ru.agimate.agentworker.MessageKind;
import ru.agimate.agentworker.SaveMessageRequest;
import ru.agimate.agentworker.SaveMessageResponse;
import ru.agimate.agentworker.TurnRole;
import ru.agimate.controlapi.database.entities.AgentRunTurn;
import ru.agimate.controlapi.database.enums.AgentTurnRole;
import ru.agimate.controlapi.database.enums.ChannelSessionMessageKind;
import ru.agimate.controlapi.service.AgentRunPromptService;
import ru.agimate.controlapi.service.AgentRunTurnService;
import ru.agimate.controlapi.service.channel.MessageLogService;
import ru.agimate.controlapi.service.dto.MessageError;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

/**
 * Контракт {@code GetTurn}: реплей воркера перечитывает ход отсюда вместо чекпоинта, поэтому
 * аргументы вызовов тулов едут дословно, а {@code thinking} выводится из {@code thinking_text} —
 * от него зависит число durable-шагов строк прогресса.
 */
@DisplayName("MessageLogGrpcService — контракты GetTurn и SaveMessage")
class MessageLogGrpcServiceTest {

    @Test
    @DisplayName("assistant-ход: текст, рассуждение целиком и вызовы тулов с аргументами без обрезки")
    void assistantTurnVerbatim() {
        String longArgs = "{\"q\":\"" + "x".repeat(10_000) + "\"}";
        AgentRunTurn turn = AgentRunTurn.builder()
                .role(AgentTurnRole.ASSISTANT)
                .text("looking it up")
                .thinkingText("сначала посчитаю")
                .toolCalls(List.of(Map.of("id", "c1", "name", "web.search", "argumentsJson", longArgs)))
                .build();

        GetTurnResponse response = MessageLogGrpcService.toProto(turn);

        assertEquals(TurnRole.TURN_ROLE_ASSISTANT, response.getRole());
        assertEquals("looking it up", response.getText());
        // Не флаг: реплей пересобирает из этого хода то же сообщение, что ушло провайдеру, а
        // провайдер в режиме размышления требует своё рассуждение обратно.
        assertEquals("сначала посчитаю", response.getThinkingText());
        // Флаг всё ещё выставляется — его читает воркер прошлого релиза, пока идёт выкатка.
        assertTrue(response.getThinking());
        assertEquals(1, response.getToolCallsCount());
        assertEquals("c1", response.getToolCalls(0).getId());
        assertEquals("web.search", response.getToolCalls(0).getName());
        assertEquals(longArgs, response.getToolCalls(0).getArgumentsJson());
    }

    @Test
    @DisplayName("ход без рассуждения и без вызовов: thinking_text пуст, пустые списки, текст пустой")
    void plainTurn() {
        AgentRunTurn turn = AgentRunTurn.builder().role(AgentTurnRole.USER).build();

        GetTurnResponse response = MessageLogGrpcService.toProto(turn);

        assertEquals(TurnRole.TURN_ROLE_USER, response.getRole());
        assertEquals("", response.getThinkingText());
        assertFalse(response.getThinking());
        assertEquals("", response.getText());
        assertEquals(0, response.getToolCallsCount());
        assertEquals(0, response.getToolResultsCount());
    }

    @Test
    @DisplayName("tool-ход: результаты с флагом failed")
    void toolTurn() {
        AgentRunTurn turn = AgentRunTurn.builder()
                .role(AgentTurnRole.TOOL)
                .toolResults(List.of(Map.of("id", "c1", "name", "web.search",
                        "outputJson", "{\"error\":\"boom\"}", "failed", true)))
                .build();

        GetTurnResponse response = MessageLogGrpcService.toProto(turn);

        assertEquals(TurnRole.TURN_ROLE_TOOL, response.getRole());
        assertEquals(1, response.getToolResultsCount());
        assertTrue(response.getToolResults(0).getFailed());
        assertEquals("{\"error\":\"boom\"}", response.getToolResults(0).getOutputJson());
    }

    @Test
    @DisplayName("ERROR с error → доменный MessageError; ANSWER/без error/пустой код → null")
    void errorMapping() {
        var proto = ru.agimate.agentworker.MessageError.newBuilder()
                .setCode("plan.quota_exceeded").putParams("window", "FIVE_HOURS").build();
        SaveMessageRequest withError = SaveMessageRequest.newBuilder().setError(proto).build();

        assertEquals(new MessageError("plan.quota_exceeded", Map.of("window", "FIVE_HOURS")),
                MessageLogGrpcService.errorOf(withError, ChannelSessionMessageKind.ERROR));
        assertNull(MessageLogGrpcService.errorOf(withError, ChannelSessionMessageKind.ANSWER));
        assertNull(MessageLogGrpcService.errorOf(SaveMessageRequest.getDefaultInstance(),
                ChannelSessionMessageKind.ERROR));
        assertNull(MessageLogGrpcService.errorOf(SaveMessageRequest.newBuilder()
                        .setError(ru.agimate.agentworker.MessageError.newBuilder().setCode(" ")).build(),
                ChannelSessionMessageKind.ERROR));
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("saveMessage передаёт разобранный дескриптор в MessageLogService.save")
    void saveMessageForwardsError() {
        MessageLogService messageLogService = org.mockito.Mockito.mock(MessageLogService.class);
        org.mockito.Mockito.when(messageLogService.save(any(), any(), anyInt(), any(), any(), any(), any(), any()))
                .thenReturn(new MessageLogService.SaveResult(false, false, false));
        var service = new MessageLogGrpcService(messageLogService,
                org.mockito.Mockito.mock(AgentRunTurnService.class),
                org.mockito.Mockito.mock(AgentRunPromptService.class));
        UUID agentId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        var request = SaveMessageRequest.newBuilder()
                .setAgentId(agentId.toString()).setRunId(runId.toString()).setSeq(4)
                .setKind(MessageKind.MESSAGE_KIND_ERROR).setText("лимит")
                .setError(ru.agimate.agentworker.MessageError.newBuilder()
                        .setCode("plan.quota_exceeded").putParams("window", "FIVE_HOURS"))
                .build();
        StreamObserver<SaveMessageResponse> observer = org.mockito.Mockito.mock(StreamObserver.class);

        service.saveMessage(request, observer);

        org.mockito.Mockito.verify(messageLogService).save(agentId, runId, 4,
                ChannelSessionMessageKind.ERROR, null, "лимит", null,
                new MessageError("plan.quota_exceeded", Map.of("window", "FIVE_HOURS")));
        org.mockito.Mockito.verify(observer).onCompleted();
    }
}
