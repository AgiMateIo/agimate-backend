package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;

/**
 * One row of a grouped journal read: the group's identifier plus its points, tokens and call count.
 * The three breakdown queries share it, so {@code key} is what the grouping selects — a UUID rendered
 * as text for an agent or a connection, the model id for a model.
 */
public record BreakdownRow(String key, BigDecimal points, long tokens, long calls) {
}
