package ru.agimate.agentworker.workers.run;

import dev.dbos.transact.DBOS;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.agentworker.agent.ResponseTemplates;
import ru.agimate.agentworker.agent.error.AgentRunAborted;
import ru.agimate.agentworker.agent.error.EmptyAnswerExhausted;
import ru.agimate.agentworker.agent.error.ErrorNotice;
import ru.agimate.agentworker.agent.error.LlmCallError;
import ru.agimate.agentworker.agent.error.LlmResponseIncomplete;
import ru.agimate.agentworker.agent.error.MaxTurnsExceeded;
import ru.agimate.agentworker.grpc.AgentWorkerClient;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentRunnerTest {

    @Mock private DBOS dbos;
    @Mock private AgentWorkerClient client;
    @Mock private LlmCall llmCall;
    @Mock private ToolCallSteps toolStep;
    @Mock private ResponseTemplates templates;

    private AgentRunner runner;

    @BeforeEach
    void setUp() {
        runner = new AgentRunner(dbos, client, llmCall, toolStep, templates, 12);
    }

    @Test
    @DisplayName("лимит шагов → agent.step_limit_exceeded с limit")
    void stepLimit() {
        when(templates.maxTurns()).thenReturn("шаги кончились");

        AgentRunAborted e = runner.abortFor(new MaxTurnsExceeded("max_turns=12"), "ctx");

        assertEquals("шаги кончились", e.userNotice());
        assertEquals(new ErrorNotice("agent.step_limit_exceeded", Map.of("limit", "12")), e.error());
    }

    @Test
    @DisplayName("пустой ответ → llm.empty_response без параметров")
    void emptyAnswer() {
        when(templates.emptyAnswer()).thenReturn("пустой ответ");

        AgentRunAborted e = runner.abortFor(new EmptyAnswerExhausted("empty"), "ctx");

        assertEquals("пустой ответ", e.userNotice());
        assertEquals(new ErrorNotice("llm.empty_response", Map.of()), e.error());
    }

    @Test
    @DisplayName("LENGTH и BROKEN → llm.response_truncated с reason, но разные тексты; фильтр → llm.response_filtered")
    void incomplete() {
        when(templates.truncated()).thenReturn("обрезано");
        when(templates.streamBroken()).thenReturn("оборвано");
        when(templates.filtered()).thenReturn("отфильтровано");

        AgentRunAborted length = runner.abortFor(
                new LlmResponseIncomplete(LlmResponseIncomplete.Reason.LENGTH), "ctx");
        assertEquals("обрезано", length.userNotice());
        assertEquals(new ErrorNotice("llm.response_truncated", Map.of("reason", "LENGTH")), length.error());

        AgentRunAborted broken = runner.abortFor(
                new LlmResponseIncomplete(LlmResponseIncomplete.Reason.BROKEN), "ctx");
        assertEquals("оборвано", broken.userNotice());
        assertEquals(new ErrorNotice("llm.response_truncated", Map.of("reason", "BROKEN")), broken.error());

        AgentRunAborted filtered = runner.abortFor(
                new LlmResponseIncomplete(LlmResponseIncomplete.Reason.CONTENT_FILTER), "ctx");
        assertEquals("отфильтровано", filtered.userNotice());
        assertEquals(new ErrorNotice("llm.response_filtered", Map.of()), filtered.error());
    }

    @Test
    @DisplayName("HTTP 401/403 → llm.auth_failed с httpStatus")
    void authFailed() {
        when(templates.authError()).thenReturn("проверь ключ");

        for (int status : List.of(401, 403)) {
            AgentRunAborted e = runner.abortFor(new LlmCallError(status, "unauthorized"), "ctx");
            assertEquals("проверь ключ", e.userNotice());
            assertEquals(new ErrorNotice("llm.auth_failed", Map.of("httpStatus", String.valueOf(status))),
                    e.error());
        }
    }

    @Test
    @DisplayName("прочая ошибка модели → llm.call_failed; httpStatus есть только у HTTP-ошибки")
    void callFailed() {
        when(templates.modelError()).thenReturn("ошибка модели");

        AgentRunAborted http = runner.abortFor(new LlmCallError(503, "overloaded"), "ctx");
        assertEquals("ошибка модели", http.userNotice());
        assertEquals(new ErrorNotice("llm.call_failed", Map.of("httpStatus", "503")), http.error());

        AgentRunAborted network = runner.abortFor(new LlmCallError(null, "timeout"), "ctx");
        assertEquals(new ErrorNotice("llm.call_failed", Map.of()), network.error());
    }

    @Test
    @DisplayName("userFacing-ошибка (квота) переносит дескриптор как есть")
    void userFacingKeepsDescriptor() {
        ErrorNotice notice = new ErrorNotice("plan.quota_exceeded", Map.of("window", "WEEK"));

        AgentRunAborted e = runner.abortFor(new LlmCallError(null, "лимит", true, notice), "ctx");

        assertEquals("лимит", e.userNotice());
        assertEquals(notice, e.error());
    }

    @Test
    @DisplayName("userFacing без дескриптора (старый control-api) → error == null, не llm.call_failed")
    void userFacingWithoutDescriptorStaysNull() {
        AgentRunAborted e = runner.abortFor(new LlmCallError(null, "лимит", true, null), "ctx");

        assertEquals("лимит", e.userNotice());
        assertNull(e.error());
    }

    @Test
    @DisplayName("инфра-сбой → internal.error без параметров")
    void infraFailure() {
        when(templates.infraError()).thenReturn("внутренняя ошибка");
        ChannelMessageLog log = mock(ChannelMessageLog.class);

        runner.reportInfraFailure(log, "boom");

        verify(log).error("внутренняя ошибка", new ErrorNotice("internal.error", Map.of()));
    }
}
