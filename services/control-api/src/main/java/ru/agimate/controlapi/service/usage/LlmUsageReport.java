package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.LlmPurpose;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * One LLM call as the caller knows it. {@code callId} is the journal idempotency key and
 * {@code occurredAt} is null when the call has just finished and the meter's clock is the timestamp.
 *
 * <p>The counts and the amount come from the worker/provider, so they are untrusted: a negative
 * token count would subtract from every sum it reaches, and a non-positive or absurd amount would
 * shrink the user's spend instead of billing it. Both are sanitized on construction — an unusable
 * amount becomes «no report», so the price tables decide.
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

    /** A single call cannot plausibly cost more than this in roubles; anything larger is not a price. */
    public static final BigDecimal MAX_REPORTED_COST_RUB = BigDecimal.valueOf(1_000_000);
    /**
     * A rouble amount is money to the point's six digits; a scale outside this window is an absurd
     * exponent (for example {@code 1e-999999999}), not a price.
     */
    public static final int MAX_COST_SCALE = 12;
    /** Guards NUMERIC(20,6) against a mantissa that would round into an unbounded integer part. */
    private static final int MAX_COST_PRECISION = 30;

    public LlmUsageReport {
        // The journal row cannot represent a call without a provider or a purpose; fail with the
        // field's name instead of an opaque constraint violation later.
        providerId = requireNonNull(providerId, "providerId");
        purpose = requireNonNull(purpose, "purpose");
        inputTokens = Math.max(0, inputTokens);
        outputTokens = Math.max(0, outputTokens);
        cacheReadTokens = nonNegative(cacheReadTokens);
        cacheWriteTokens = nonNegative(cacheWriteTokens);
        reportedCostRub = validCost(reportedCostRub);
    }

    private static Integer nonNegative(Integer value) {
        return value == null ? null : Math.max(0, value);
    }

    private static BigDecimal validCost(BigDecimal costRub) {
        if (costRub == null || costRub.signum() <= 0
                || costRub.scale() < -MAX_COST_SCALE || costRub.scale() > MAX_COST_SCALE
                || costRub.precision() > MAX_COST_PRECISION
                || costRub.compareTo(MAX_REPORTED_COST_RUB) > 0) {
            return null;
        }
        return costRub;
    }
}
