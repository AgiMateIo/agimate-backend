package ru.agimate.controlapi.database.projections;

import java.util.UUID;

/** Number of user assignments for one plan, grouped in SQL. */
public interface PlanAssignmentCountProjection {

    UUID getPlanId();

    long getPlanCount();
}
