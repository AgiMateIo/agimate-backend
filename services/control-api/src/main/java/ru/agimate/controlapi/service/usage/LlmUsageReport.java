package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.LlmPurpose;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One LLM call as the caller knows it. {@code callId} is the journal idempotency key;
 * {@code reportedCostRub} is the provider's own money amount when it states one — it wins over the
 * price tables; {@code occurredAt} is null when the call has just finished and the meter's clock is
 * the timestamp.
 */
public record LlmUsageReport(
        String callId,
        UUID runId,
        UUID agentId,
        UUID userId,
        UUID providerId,
        String model,
        LlmPurpose purpose,
        int inputTokens,
        int outputTokens,
        Integer cacheReadTokens,
        Integer cacheWriteTokens,
        BigDecimal reportedCostRub,
        LocalDateTime occurredAt) {
}
