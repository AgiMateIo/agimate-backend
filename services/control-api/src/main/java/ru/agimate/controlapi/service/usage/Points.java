package ru.agimate.controlapi.service.usage;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Usage cost in points — hundredths of a US dollar (1 USD = 100 points), kept to 10^-6 so that a
 * single call's sub-point cost is not lost. Rounding happens once, at the boundary: {@link #raw}
 * accumulates at scale 12 and {@link #of} lands on {@link #SCALE}.
 */
public record Points(BigDecimal value) {

    public static final int SCALE = 6;
    public static final Points ZERO = of(BigDecimal.ZERO);

    private static final BigDecimal ONE_MILLION = BigDecimal.valueOf(1_000_000);

    /** The only place that rounds: a sum of raw parts is rounded once, not per addend. */
    public static Points of(BigDecimal value) {
        return new Points(value.setScale(SCALE, RoundingMode.HALF_UP));
    }

    /** Points for {@code tokens} at a rate given per million tokens, unrounded. */
    public static BigDecimal raw(long tokens, BigDecimal pointsPerMillion) {
        return BigDecimal.valueOf(tokens)
                .multiply(pointsPerMillion)
                .divide(ONE_MILLION, 12, RoundingMode.HALF_UP);
    }

    public static Points tokens(long tokens, BigDecimal pointsPerMillion) {
        return of(raw(tokens, pointsPerMillion));
    }

    /** Accumulates raw parts without rounding; the caller rounds {@link #of} once at the end. */
    public Points add(Points other) {
        return new Points(value.add(other.value));
    }

    public BigDecimal toBigDecimal() {
        return value;
    }
}
