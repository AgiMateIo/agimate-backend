package ru.agimate.controlapi.connectors.internal.sessions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.repositories.AgentRunTurnRepository;
import ru.agimate.controlapi.database.repositories.AgentSessionRepository;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.session.compaction.SessionCompactionService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SessionsToolService: компакция не роняет джобу")
class SessionsToolServiceTest {

    private static final UUID SESSION_ID = UUID.randomUUID();

    @Mock
    private AgentRunTurnRepository turnRepository;
    @Mock
    private AgentSessionRepository sessionRepository;
    @Mock
    private SessionCompactionService compactionService;

    @InjectMocks
    private SessionsToolService service;

    @Test
    @DisplayName("исчерпанный план пропускает компакцию без ошибки")
    void exhaustedPlanSkipsCompaction() {
        when(compactionService.maintain(SESSION_ID))
                .thenThrow(new QuotaExceededException("Недельный лимит плана «Free» исчерпан."));

        Map<String, Object> result = service.compact(SESSION_ID);

        assertEquals(Map.of("done", List.of()), result);
    }
}
