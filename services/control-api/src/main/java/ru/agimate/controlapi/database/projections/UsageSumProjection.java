package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;

/** Points and tokens of a set of {@code usage_counters} rows, summed by the database. */
public interface UsageSumProjection {
    BigDecimal getPoints();
    long getTokens();
}
