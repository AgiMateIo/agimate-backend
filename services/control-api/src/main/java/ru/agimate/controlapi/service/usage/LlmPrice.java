package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.PricingMode;

import java.math.BigDecimal;

/**
 * The effective price of one LLM call: token classes in points per million tokens plus a flat
 * per-call price, which is how image models are billed. Tokens are summed unrounded and rounded
 * once, so four sub-point articles do not vanish one by one.
 */
public record LlmPrice(BigDecimal inputPointsPerMtok, BigDecimal outputPointsPerMtok,
                       BigDecimal cacheReadPointsPerMtok, BigDecimal cacheWritePointsPerMtok,
                       BigDecimal callPoints, PricingMode mode) {

    public Points pointsFor(long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens) {
        BigDecimal total = Points.raw(inputTokens, rate(inputPointsPerMtok))
                .add(Points.raw(outputTokens, rate(outputPointsPerMtok)))
                .add(Points.raw(cacheReadTokens, rate(cacheReadPointsPerMtok)))
                .add(Points.raw(cacheWriteTokens, rate(cacheWritePointsPerMtok)))
                .add(rate(callPoints));
        return Points.of(total);
    }

    /** A null rate means the class is not priced and contributes nothing, not a billing failure. */
    private static BigDecimal rate(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
