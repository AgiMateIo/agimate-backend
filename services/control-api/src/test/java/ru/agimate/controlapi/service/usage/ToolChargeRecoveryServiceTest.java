package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.repository.Query;
import ru.agimate.controlapi.abac.AccessEffect;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.repositories.UsageQueryRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ToolChargeRecoveryService: досписывание оплаченных вызовов после сбоя")
class ToolChargeRecoveryServiceTest {

    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 4, 12, 0);
    private static final LocalDateTime FINISH_AT = LocalDateTime.of(2026, 12, 5, 9, 45, 10);
    private static final int LIMIT = 500;

    private static final UUID TOOL_CALL_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID RUN_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();
    private static final String CONNECTOR_CODE = "telegram";
    private static final String TOOL_NAME = "send_message";

    @Mock
    private UsageQueryRepository queryRepository;
    @Mock
    private ToolPricer toolPricer;
    @Mock
    private UsageMeter usageMeter;

    @InjectMocks
    private ToolChargeRecoveryService service;

    @Nested
    @DisplayName("досписывание")
    class Recover {

        @Test
        @DisplayName("недосписанный вызов: отчёт из строки, occurredAt = finishAt, а не текущее время")
        void finishedUnchargedRowIsChargedWithItsOwnTimestamp() {
            when(queryRepository.findUnchargedToolCalls(FROM, UsageCallIds.TOOL_PREFIX, LIMIT))
                    .thenReturn(List.of(toolCall()));
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME)).thenReturn(billable());
            when(usageMeter.recordTool(any())).thenReturn(false);

            int charged = service.recover(FROM, LIMIT);

            assertEquals(1, charged);
            ArgumentCaptor<ToolUsageReport> report = ArgumentCaptor.forClass(ToolUsageReport.class);
            verify(usageMeter).recordTool(report.capture());
            assertEquals(new ToolUsageReport(TOOL_CALL_ID, USER_ID, AGENT_ID, RUN_ID,
                    CONNECTION_ID.toString(), CONNECTOR_CODE, TOOL_NAME, FINISH_AT), report.getValue());
        }

        @Test
        @DisplayName("уже списанный вызов запрос не возвращает — метчик не тронут")
        void alreadyChargedRowIsNeverReturned() {
            when(queryRepository.findUnchargedToolCalls(FROM, UsageCallIds.TOOL_PREFIX, LIMIT))
                    .thenReturn(List.of());

            int charged = service.recover(FROM, LIMIT);

            assertEquals(0, charged);
            verifyNoInteractions(usageMeter);
        }

        @Test
        @DisplayName("гонка с живым списанием: метчик ответил duplicate — не считается")
        void duplicateRaceIsNotCountedAsCharged() {
            when(queryRepository.findUnchargedToolCalls(FROM, UsageCallIds.TOOL_PREFIX, LIMIT))
                    .thenReturn(List.of(toolCall()));
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME)).thenReturn(billable());
            when(usageMeter.recordTool(any())).thenReturn(true);

            assertEquals(0, service.recover(FROM, LIMIT));
        }

        @Test
        @DisplayName("бесплатный тул: метчик не вызывается, вызов пропущен")
        void freeToolIsSkipped() {
            when(queryRepository.findUnchargedToolCalls(FROM, UsageCallIds.TOOL_PREFIX, LIMIT))
                    .thenReturn(List.of(toolCall()));
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME))
                    .thenReturn(new ToolPrice(Points.ZERO, PricingMode.FREE));

            int charged = service.recover(FROM, LIMIT);

            assertEquals(0, charged);
            verifyNoInteractions(usageMeter);
        }

        @Test
        @DisplayName("смешанная порция: бесплатная строка не списывается, платная — списывается")
        void freeRowDoesNotConsumeTheBatch() {
            ToolCallLog priced = toolCall(TOOL_CALL_ID, TOOL_NAME);
            ToolCallLog free = toolCall(UUID.randomUUID(), "free_tool");
            when(queryRepository.findUnchargedToolCalls(FROM, UsageCallIds.TOOL_PREFIX, LIMIT))
                    .thenReturn(List.of(free, priced));
            when(toolPricer.toolPrice(CONNECTOR_CODE, "free_tool"))
                    .thenReturn(new ToolPrice(Points.ZERO, PricingMode.FREE));
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME)).thenReturn(billable());
            when(usageMeter.recordTool(any())).thenReturn(false);

            assertEquals(1, service.recover(FROM, LIMIT));
            ArgumentCaptor<ToolUsageReport> report = ArgumentCaptor.forClass(ToolUsageReport.class);
            verify(usageMeter).recordTool(report.capture());
            assertEquals(TOOL_CALL_ID, report.getValue().toolCallId());
        }

        @Test
        @DisplayName("сбой на одной строке не обрывает остальные")
        void oneFailureDoesNotStopTheRest() {
            ToolCallLog broken = toolCall();
            ToolCallLog healthy = toolCall();
            when(queryRepository.findUnchargedToolCalls(FROM, UsageCallIds.TOOL_PREFIX, LIMIT))
                    .thenReturn(List.of(broken, healthy));
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME)).thenReturn(billable());
            when(usageMeter.recordTool(any()))
                    .thenThrow(new IllegalStateException("boom"))
                    .thenReturn(false);

            int charged = service.recover(FROM, LIMIT);

            assertEquals(1, charged);
        }

        @Test
        @DisplayName("вызов с ошибкой не списывается, даже если запрос вернул строку")
        void erroredRowIsNotCharged() {
            ToolCallLog failed = toolCall();
            failed.setError("provider exploded");
            when(queryRepository.findUnchargedToolCalls(FROM, UsageCallIds.TOOL_PREFIX, LIMIT))
                    .thenReturn(List.of(failed));

            int charged = service.recover(FROM, LIMIT);

            assertEquals(0, charged);
            verifyNoInteractions(toolPricer, usageMeter);
        }

        @Test
        @DisplayName("вызов, запрещённый ABAC, не списывается")
        void refusedRowIsNotCharged() {
            ToolCallLog refused = toolCall();
            refused.setAccessEffect(AccessEffect.DENY);
            when(queryRepository.findUnchargedToolCalls(FROM, UsageCallIds.TOOL_PREFIX, LIMIT))
                    .thenReturn(List.of(refused));

            int charged = service.recover(FROM, LIMIT);

            assertEquals(0, charged);
            verifyNoInteractions(toolPricer, usageMeter);
        }

        @Test
        @DisplayName("контракт запроса: неуспешный и запрещённый вызов отсекаются в SQL")
        void queryContractExcludesUnsuccessfulCalls() throws NoSuchMethodException {
            String sql = UsageQueryRepository.class
                    .getMethod("findUnchargedToolCalls", LocalDateTime.class, String.class, int.class)
                    .getAnnotation(Query.class).value()
                    .replaceAll("\\s+", " ");

            assertTrue(sql.contains("AND t.error IS NULL"), sql);
            assertTrue(sql.contains("AND (t.access_effect IS NULL OR t.access_effect = 'ALLOW')"), sql);
        }
    }

    private static ToolPrice billable() {
        return new ToolPrice(Points.of(new BigDecimal("2.5")), PricingMode.ESTIMATE);
    }

    private static ToolCallLog toolCall() {
        return toolCall(TOOL_CALL_ID, TOOL_NAME);
    }

    private static ToolCallLog toolCall(UUID id, String name) {
        return ToolCallLog.builder()
                .id(id)
                .userId(USER_ID)
                .agentId(AGENT_ID)
                .runId(RUN_ID)
                .connectionId(CONNECTION_ID.toString())
                .connectorCode(CONNECTOR_CODE)
                .name(name)
                .finishAt(FINISH_AT)
                .build();
    }
}
