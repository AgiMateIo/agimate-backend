package ru.agimate.controlapi.database.enums;

/**
 * What changed the user's plan in a history row: {@link #ADMIN_ASSIGN} — an operator assigned a
 * plan, {@link #ADMIN_UNASSIGN} — an operator removed it and returned the user to {@code free},
 * {@link #GIFT_GRANT} — the user received the plan as a gift.
 */
public enum PlanChangeCause {
    ADMIN_ASSIGN,
    ADMIN_UNASSIGN,
    GIFT_GRANT
}
