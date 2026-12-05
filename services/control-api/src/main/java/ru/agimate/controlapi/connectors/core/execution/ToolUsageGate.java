package ru.agimate.controlapi.connectors.core.execution;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.connectors.core.ToolUsageMode;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.usage.QuotaScope;
import ru.agimate.controlapi.service.usage.ToolUsageReport;
import ru.agimate.controlapi.service.usage.UsageMeter;
import ru.agimate.controlapi.service.usage.UsageQuotaEnforcer;

import java.util.Optional;

/**
 * The one place a {@link ToolUsageMode#BILLABLE} tool call meets its quota: a check before the call
 * and a charge after it. Straddling the call instead of reserving means N calls in flight may overrun
 * the limit by N calls' worth — the documented guarantee of a soft quota; an atomic reserve belongs
 * to balance-based billing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ToolUsageGate {

    /** Agent-facing: every tool error is English, while the enforcer's own message is written for a human. */
    static final String REFUSAL =
            "Tool call not allowed: the usage limit for this tool is exhausted. "
                    + "It frees up as older usage ages out.";

    private final UsageQuotaEnforcer quotaEnforcer;
    private final UsageMeter usageMeter;

    /** @return the refusal text when the tool's quota is exhausted; empty — the call may run */
    public Optional<String> check(ToolCallLog toolCallLog) {
        try {
            quotaEnforcer.check(
                    new QuotaScope.ToolScope(toolCallLog.getConnectorCode(), toolCallLog.getName()),
                    toolCallLog.getUserId());
            return Optional.empty();
        } catch (QuotaExceededException e) {
            // The original message is human-facing Russian — the agent gets the English refusal instead.
            log.info("Tool '{}.{}' refused by quota (call {}): {}",
                    toolCallLog.getConnectorCode(), toolCallLog.getName(), toolCallLog.getId(), e.getMessage());
            return Optional.of(REFUSAL);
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
}
