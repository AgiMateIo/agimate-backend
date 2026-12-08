package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;

/** One slice's points and calls over both plan windows, summed by the database. */
public interface PlanUsageRowProjection {
    String getResource();
    String getModelPurpose();
    String getConnectorCode();
    String getToolName();
    BigDecimal getPoints5h();
    Long getCalls5h();
    BigDecimal getPointsWeek();
    Long getCallsWeek();
}
