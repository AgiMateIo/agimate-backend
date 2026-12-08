package ru.agimate.controlapi.connectors.core.execution;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.usage.Points;
import ru.agimate.controlapi.service.usage.ToolPrice;
import ru.agimate.controlapi.service.usage.ToolPricer;
import ru.agimate.controlapi.service.usage.ToolUsageReport;
import ru.agimate.controlapi.service.usage.UsageMeter;
import ru.agimate.controlapi.service.usage.plan.PlanQuotaEnforcer;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ToolUsageGate")
class ToolUsageGateTest {

    private static final UUID LOG_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID RUN_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();
    private static final String CONNECTOR = "web";
    private static final String TOOL = "web_search";

    @Mock
    private PlanQuotaEnforcer planEnforcer;
    @Mock
    private UsageMeter usageMeter;
    @Mock
    private ToolPricer toolPricer;

    @InjectMocks
    private ToolUsageGate gate;

    @Test
    @DisplayName("тул без строки в таблице цен бесплатен: план не проверяется")
    void unpricedToolSkipsQuota() {
        when(toolPricer.toolPrice(CONNECTOR, TOOL)).thenReturn(new ToolPrice(Points.ZERO, PricingMode.FREE));

        assertEquals(Optional.empty(), gate.check(log()));
        verifyNoInteractions(planEnforcer);
    }

    @Test
    @DisplayName("тарифицированный инструмент проверяется планом")
    void pricedToolChecksThePlan() {
        priced();

        assertEquals(Optional.empty(), gate.check(log()));
        verify(planEnforcer).checkTool(USER_ID, CONNECTOR, TOOL);
    }

    @Test
    @DisplayName("отказ квоты возвращает английский текст для агента, а не сообщение исключения")
    void refusalReturnsAgentFacingMessage() {
        priced();
        doThrow(new QuotaExceededException("Дневной лимит трат на инструмент «web.web_search» исчерпан."))
                .when(planEnforcer).checkTool(any(), any(), any());

        Optional<String> refusal = gate.check(log());

        assertEquals(Optional.of("Tool call not allowed: the usage limit for this tool is exhausted. "
                + "It frees up when the current window resets."), refusal);
        assertFalse(refusal.orElseThrow().contains("исчерпан"), refusal.orElseThrow());
        verify(planEnforcer).checkTool(USER_ID, CONNECTOR, TOOL);
    }

    @Test
    @DisplayName("отказ называет недельное окно")
    void refusalNamesTheWeeklyWindow() {
        priced();
        doThrow(new QuotaExceededException("Лимит исчерпан", UsageWindowKind.WEEK))
                .when(planEnforcer).checkTool(any(), any(), any());

        assertEquals(Optional.of("Tool call not allowed: the usage limit for this tool is exhausted"
                        + " in the weekly window. It frees up when the current window resets."),
                gate.check(log()));
    }

    @Test
    @DisplayName("отказ называет пятичасовое окно")
    void refusalNamesTheFiveHourWindow() {
        priced();
        doThrow(new QuotaExceededException("Лимит исчерпан", UsageWindowKind.FIVE_HOURS))
                .when(planEnforcer).checkTool(any(), any(), any());

        assertEquals(Optional.of("Tool call not allowed: the usage limit for this tool is exhausted"
                        + " in the five-hour window. It frees up when the current window resets."),
                gate.check(log()));
    }

    @Test
    @DisplayName("списание несёт id вызова, владельца, соединение и момент завершения")
    void chargeMapsTheReport() {
        LocalDateTime finishAt = LocalDateTime.of(2026, 12, 5, 12, 30);
        ToolCallLog log = log();
        log.setFinishAt(finishAt);

        gate.charge(log);

        verify(usageMeter).recordTool(new ToolUsageReport(
                LOG_ID, USER_ID, AGENT_ID, RUN_ID, CONNECTION_ID.toString(),
                CONNECTOR, TOOL, finishAt));
    }

    @Test
    @DisplayName("без finishAt момент не подставляется — его выберет метр")
    void chargeWithoutFinishAtLeavesItNull() {
        gate.charge(log());

        verify(usageMeter).recordTool(new ToolUsageReport(
                LOG_ID, USER_ID, AGENT_ID, RUN_ID, CONNECTION_ID.toString(),
                CONNECTOR, TOOL, null));
    }

    @Test
    @DisplayName("сбой списания не выходит наружу — вызов уже состоялся")
    void chargeFailureIsSwallowed() {
        when(usageMeter.recordTool(any())).thenThrow(new IllegalStateException("db is down"));

        assertDoesNotThrow(() -> gate.charge(log()));
    }

    private void priced() {
        when(toolPricer.toolPrice(CONNECTOR, TOOL))
                .thenReturn(new ToolPrice(Points.of(BigDecimal.ONE), PricingMode.ESTIMATE));
    }

    private static ToolCallLog log() {
        return ToolCallLog.builder()
                .id(LOG_ID)
                .userId(USER_ID)
                .agentId(AGENT_ID)
                .runId(RUN_ID)
                .connectorCode(CONNECTOR)
                .connectionId(CONNECTION_ID.toString())
                .externalId("ext-1")
                .name(TOOL)
                .build();
    }
}
