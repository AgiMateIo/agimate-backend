package ru.agimate.controlapi.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.common.util.JsonUtils;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentRun;
import ru.agimate.controlapi.database.repositories.AgentRunPromptRepository;
import ru.agimate.controlapi.database.repositories.AgentRunRepository;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AgentRunPromptService")
class AgentRunPromptServiceTest {

    private static final UUID RUN_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final String PROMPT_JSON = "[{\"role\":\"SYSTEM\",\"text\":\"sys\"},"
            + "{\"role\":\"USER\",\"text\":\"hi\"}]";

    @Mock
    private AgentRunRepository agentRunRepository;

    @Mock
    private AgentRunPromptRepository promptRepository;

    @InjectMocks
    private AgentRunPromptService service;

    private AgentRun run(UUID ownerAgentId) {
        AgentRun run = mock(AgentRun.class);
        Agent agent = mock(Agent.class);
        when(run.getAgent()).thenReturn(agent);
        when(agent.getId()).thenReturn(ownerAgentId);
        return run;
    }

    @Test
    @DisplayName("снимка ещё нет → вставляет нормализованный JSON, stored=true")
    void firstWriteStores() {
        AgentRun run = run(AGENT_ID);
        when(agentRunRepository.findById(RUN_ID)).thenReturn(Optional.of(run));
        when(promptRepository.insertIgnoreConflict(eq(RUN_ID), anyString())).thenReturn(1);

        AgentRunPromptService.SaveResult result = service.save(AGENT_ID, RUN_ID, PROMPT_JSON);

        assertTrue(result.stored());
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(promptRepository).insertIgnoreConflict(eq(RUN_ID), captor.capture());
        JsonNode stored = JsonUtils.toJsonNodeOrNull(captor.getValue());
        assertTrue(stored.isArray());
        assertEquals("sys", stored.get(0).get("text").asText());
    }

    @Test
    @DisplayName("снимок уже есть → first-write-wins, stored=false, повторно не пишется")
    void secondWriteIgnored() {
        AgentRun run = run(AGENT_ID);
        when(agentRunRepository.findById(RUN_ID)).thenReturn(Optional.of(run));
        when(promptRepository.existsById(RUN_ID)).thenReturn(true);

        AgentRunPromptService.SaveResult result = service.save(AGENT_ID, RUN_ID, PROMPT_JSON);

        assertFalse(result.stored());
        verify(promptRepository).existsById(RUN_ID);
        verify(promptRepository, never()).insertIgnoreConflict(any(), any());
    }

    @Test
    @DisplayName("снимок уже есть, а replay прислал битый JSON → всё равно no-op, stored=false")
    void existingPromptIgnoresMalformedReplay() {
        AgentRun run = run(AGENT_ID);
        when(agentRunRepository.findById(RUN_ID)).thenReturn(Optional.of(run));
        when(promptRepository.existsById(RUN_ID)).thenReturn(true);

        AgentRunPromptService.SaveResult result = service.save(AGENT_ID, RUN_ID, "{broken");

        assertFalse(result.stored());
        verify(promptRepository, never()).insertIgnoreConflict(any(), any());
    }

    @Test
    @DisplayName("ран не найден → NotFoundStatusException")
    void runNotFound() {
        when(agentRunRepository.findById(RUN_ID)).thenReturn(Optional.empty());

        assertThrows(NotFoundStatusException.class, () -> service.save(AGENT_ID, RUN_ID, PROMPT_JSON));
        verifyNoInteractions(promptRepository);
    }

    @Test
    @DisplayName("ран принадлежит другому агенту → BadRequestStatusException")
    void agentMismatch() {
        AgentRun run = run(UUID.randomUUID());
        when(agentRunRepository.findById(RUN_ID)).thenReturn(Optional.of(run));

        assertThrows(BadRequestStatusException.class, () -> service.save(AGENT_ID, RUN_ID, PROMPT_JSON));
        verifyNoInteractions(promptRepository);
    }

    @Test
    @DisplayName("пустой prompt_json → BadRequestStatusException, ран не читается")
    void blankPromptRejected() {
        assertThrows(BadRequestStatusException.class, () -> service.save(AGENT_ID, RUN_ID, "  "));
        verifyNoInteractions(agentRunRepository, promptRepository);
    }

    @Test
    @DisplayName("невалидный JSON → BadRequestStatusException")
    void invalidJsonRejected() {
        AgentRun run = run(AGENT_ID);
        when(agentRunRepository.findById(RUN_ID)).thenReturn(Optional.of(run));

        assertThrows(BadRequestStatusException.class, () -> service.save(AGENT_ID, RUN_ID, "{not json"));
        verify(promptRepository).existsById(RUN_ID);
        verify(promptRepository, never()).insertIgnoreConflict(any(), any());
    }
}
