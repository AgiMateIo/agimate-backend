package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One user's sliding peak over 5 hours and 7 days plus the period totals, all platform points.
 */
public record PlanUserPeakRow(UUID userId,
                              BigDecimal peak5h,
                              BigDecimal peakWeek,
                              BigDecimal points,
                              long calls) {
}
