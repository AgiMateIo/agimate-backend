package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;
import java.util.UUID;

/** One recently updated balance row and its journal sum over the same slice and window. */
public interface UsageDriftRowProjection {

    UUID getId();

    UUID getUserId();

    String getWindowKind();

    String getResource();

    BigDecimal getPoints();

    Long getTokens();

    String getConnectorCode();

    String getToolName();

    BigDecimal getJournalPoints();

    Long getJournalTokens();
}
