package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;

/** Points, tokens and calls of a set of usage rows, summed by the database. */
public interface UsageSumProjection {
    BigDecimal getPoints();
    long getTokens();
    long getRequests();
}
