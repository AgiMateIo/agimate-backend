package ru.agimate.controlapi.service.usage.plan;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

public record Percentiles(int users, BigDecimal mean, BigDecimal p50, BigDecimal p90,
                          BigDecimal p99, BigDecimal max) {

    private static final int SCALE = 6;
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE);

    public static Percentiles of(List<BigDecimal> values) {
        if (values.isEmpty()) {
            return new Percentiles(0, ZERO, ZERO, ZERO, ZERO, ZERO);
        }
        List<BigDecimal> sorted = new ArrayList<>(values);
        sorted.sort(null);
        int count = sorted.size();
        BigDecimal sum = sorted.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal mean = sum.divide(BigDecimal.valueOf(count), SCALE, RoundingMode.HALF_UP);
        return new Percentiles(count, mean,
                percentile(sorted, 50),
                percentile(sorted, 90),
                percentile(sorted, 99),
                sorted.get(count - 1));
    }

    /** Nearest-rank: index {@code ceil(p/100 * n) - 1}, clamped to the sample. */
    private static BigDecimal percentile(List<BigDecimal> sorted, int percent) {
        int index = (int) Math.ceil(percent * (double) sorted.size() / 100) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }
}
