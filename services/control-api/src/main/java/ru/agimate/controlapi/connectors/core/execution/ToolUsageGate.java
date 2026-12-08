package ru.agimate.controlapi.connectors.core.execution;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.usage.ToolPricer;
import ru.agimate.controlapi.service.usage.ToolUsageReport;
import ru.agimate.controlapi.service.usage.UsageMeter;
import ru.agimate.controlapi.service.usage.plan.PlanQuotaEnforcer;

import java.util.Optional;

/**
 * The one place a priced tool call meets its plan limit: a check before the call and a charge after
 * it. The price is the row in {@code tool_tariffs} — the single source; a tool without one is free,
 * so neither the plan check nor the meter is touched. Straddling the call instead of reserving means
 * N calls in flight may overrun the limit by N calls' worth — the documented guarantee of a soft
 * quota; an atomic reserve belongs to balance-based billing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ToolUsageGate {

    private final PlanQuotaEnforcer planEnforcer;
    private final UsageMeter usageMeter;
    private final ToolPricer toolPricer;

    /** @return the refusal text when the tool's usage limit is exhausted; empty — the call may run */
    public Optional<String> check(ToolCallLog toolCallLog) {
        if (!priced(toolCallLog)) {
            return Optional.empty();
        }
        try {
            planEnforcer.checkTool(toolCallLog.getUserId(), toolCallLog.getConnectorCode(),
                    toolCallLog.getName());
            return Optional.empty();
        } catch (QuotaExceededException e) {
            // The original message is human-facing Russian — the agent gets the English refusal instead.
            log.info("Tool '{}.{}' refused by quota (call {}): {}",
                    toolCallLog.getConnectorCode(), toolCallLog.getName(), toolCallLog.getId(), e.getMessage());
            return Optional.of(refusal(e.getWindow()));
        }
    }

    /**
     * Charges the call after it has actually succeeded. A failure here only loses the operator's
     * money — the call itself has already happened — so it must never fail the tool.
     */
    public void charge(ToolCallLog toolCallLog) {
        try {
            usageMeter.recordTool(new ToolUsageReport(
                    toolCallLog.getId(), toolCallLog.getUserId(), toolCallLog.getAgentId(),
                    toolCallLog.getRunId(), toolCallLog.getConnectionId(),
                    toolCallLog.getConnectorCode(), toolCallLog.getName(), toolCallLog.getFinishAt()));
        } catch (Exception e) {
            // Ids only: a JDBC message can carry SQL and its parameters.
            log.warn("Failed to charge tool call {} (connector {}) with {}",
                    toolCallLog.getId(), toolCallLog.getConnectorCode(), e.getClass().getSimpleName());
        }
    }

    /** Agent-facing: every tool error is English, while the enforcer's own message is for a human. */
    private static String refusal(UsageWindowKind window) {
        return "Tool call not allowed: the usage limit for this tool is exhausted"
                + (window == null ? "" : " in the "
                        + (window == UsageWindowKind.WEEK ? "weekly" : "five-hour") + " window")
                + ". It frees up when the current window resets.";
    }

    /** A row with zero points is a deliberate free call: nothing to check, nothing to charge. */
    private boolean priced(ToolCallLog toolCallLog) {
        return toolPricer.toolPrice(toolCallLog.getConnectorCode(), toolCallLog.getName()).billable();
    }
}
