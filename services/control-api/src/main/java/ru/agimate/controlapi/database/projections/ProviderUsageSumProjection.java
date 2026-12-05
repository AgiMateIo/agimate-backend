package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;
import java.util.UUID;

/** One provider's points, tokens and calls, grouped by the database. */
public interface ProviderUsageSumProjection {
    UUID getProviderId();
    BigDecimal getPoints();
    long getTokens();
    long getRequests();
}
