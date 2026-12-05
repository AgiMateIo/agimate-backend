package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.projections.BreakdownRow;
import ru.agimate.controlapi.database.repositories.UsageQueryRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageBreakdownService: разрезы журнала по агенту, модели и коннекшену")
class UsageBreakdownServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final LocalDateTime FROM = LocalDateTime.of(2026, 11, 5, 0, 0);

    @Mock
    private UsageQueryRepository queryRepository;

    @InjectMocks
    private UsageBreakdownService service;

    private static BreakdownRow row(String key, String points, long tokens, long calls) {
        return new BreakdownRow(key, new BigDecimal(points), tokens, calls);
    }

    @Nested
    @DisplayName("разрез читает свой запрос")
    class Grouping {

        @Test
        @DisplayName("AGENT: строки возвращаются в порядке запроса")
        void agentCut() {
            List<BreakdownRow> rows = List.of(
                    row("agent-1", "7.5", 100, 2), row("agent-2", "1", 5, 1));
            when(queryRepository.byAgent(USER_ID, FROM)).thenReturn(rows);

            assertEquals(rows, service.breakdown(BreakdownGroup.AGENT, USER_ID, FROM));
        }

        @Test
        @DisplayName("MODEL: строки возвращаются как есть")
        void modelCut() {
            List<BreakdownRow> rows = List.of(row("gpt-x", "3.25", 40, 1));
            when(queryRepository.byModel(USER_ID, FROM)).thenReturn(rows);

            assertEquals(rows, service.breakdown(BreakdownGroup.MODEL, USER_ID, FROM));
        }

        @Test
        @DisplayName("CONNECTION: строки возвращаются как есть")
        void connectionCut() {
            List<BreakdownRow> rows = List.of(row("connection-1", "2", 0, 4));
            when(queryRepository.byConnection(USER_ID, FROM)).thenReturn(rows);

            assertEquals(rows, service.breakdown(BreakdownGroup.CONNECTION, USER_ID, FROM));
        }
    }

    @Nested
    @DisplayName("LLM и TOOL в одном разрезе не смешиваются")
    class ResourceIsolation {

        @Test
        @DisplayName("MODEL читает только LLM-журнал, TOOL-запрос не зовётся")
        void modelOnlyLlm() {
            when(queryRepository.byModel(USER_ID, FROM)).thenReturn(List.of());

            service.breakdown(BreakdownGroup.MODEL, USER_ID, FROM);

            verify(queryRepository).byModel(USER_ID, FROM);
            verify(queryRepository, never()).byAgent(any(), any());
            verify(queryRepository, never()).byConnection(any(), any());
        }

        @Test
        @DisplayName("CONNECTION читает только TOOL-журнал, LLM-запросы не зовутся")
        void connectionOnlyTool() {
            when(queryRepository.byConnection(USER_ID, FROM)).thenReturn(List.of());

            service.breakdown(BreakdownGroup.CONNECTION, USER_ID, FROM);

            verify(queryRepository).byConnection(USER_ID, FROM);
            verify(queryRepository, never()).byAgent(any(), any());
            verify(queryRepository, never()).byModel(any(), any());
        }

        @Test
        @DisplayName("AGENT — единственный разрез, который суммирует LLM и TOOL вместе")
        void agentSumsBothResources() {
            when(queryRepository.byAgent(USER_ID, FROM)).thenReturn(List.of());

            service.breakdown(BreakdownGroup.AGENT, USER_ID, FROM);

            verify(queryRepository).byAgent(USER_ID, FROM);
            verify(queryRepository, never()).byModel(any(), any());
            verify(queryRepository, never()).byConnection(any(), any());
        }
    }

    @Nested
    @DisplayName("пустой журнал")
    class Empty {

        @Test
        @DisplayName("нет строк — пустой список, а не null")
        void emptyResult() {
            when(queryRepository.byAgent(USER_ID, FROM)).thenReturn(List.of());

            assertTrue(service.breakdown(BreakdownGroup.AGENT, USER_ID, FROM).isEmpty());
        }
    }
}
