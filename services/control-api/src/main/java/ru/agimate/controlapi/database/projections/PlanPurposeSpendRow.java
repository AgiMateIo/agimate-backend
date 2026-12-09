package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;
import java.util.UUID;

/** One journal slice grouped by plan and model purpose, LLM platform rows only. */
public record PlanPurposeSpendRow(UUID planId, String modelPurpose, BigDecimal points, long calls) {
}
