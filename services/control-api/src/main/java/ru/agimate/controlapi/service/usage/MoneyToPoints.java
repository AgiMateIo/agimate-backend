package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/**
 * Converts a provider-reported amount in roubles into points. The rate is written to the journal
 * next to the amount, so history stays reproducible after the configured rate changes.
 */
@Component
@RequiredArgsConstructor
public class MoneyToPoints {

    private static final BigDecimal POINTS_PER_USD = BigDecimal.valueOf(100);

    private final UsageProperties properties;

    public Optional<Points> reported(BigDecimal costRub) {
        BigDecimal rubPerUsd = properties.getRubPerUsd();
        if (costRub == null || rubPerUsd == null || rubPerUsd.signum() <= 0) {
            return Optional.empty();
        }
        // The division is unrepresentable exactly; carry it finer than the target scale so that
        // Points.of performs the only rounding that matters.
        BigDecimal points = costRub.multiply(POINTS_PER_USD)
                .divide(rubPerUsd, Points.SCALE + 6, RoundingMode.HALF_UP);
        return Optional.of(Points.of(points));
    }
}
