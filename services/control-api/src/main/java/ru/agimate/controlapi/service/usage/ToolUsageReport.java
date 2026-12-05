package ru.agimate.controlapi.service.usage;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One connector tool call. {@code connectionId} stays a string because that is how the tool call log
 * carries it; the meter stores it as a UUID when it parses and as null otherwise. {@code occurredAt}
 * is null when the call has just finished and the meter's clock is the timestamp.
 */
public record ToolUsageReport(
        UUID toolCallId,
        UUID userId,
        UUID agentId,
        UUID runId,
        String connectionId,
        String connectorCode,
        String toolName,
        LocalDateTime occurredAt) {
}
