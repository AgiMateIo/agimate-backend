package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;
import java.util.UUID;

/** One journal slice grouped by plan, connector and tool, TOOL platform rows only. */
public record PlanToolSpendRow(UUID planId,
                               String connectorCode,
                               String toolName,
                               BigDecimal points,
                               long calls) {
}
