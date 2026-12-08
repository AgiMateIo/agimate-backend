package ru.agimate.controlapi.database.enums;

/**
 * Who paid for a usage row: {@link #PLATFORM} — an operator-owned provider or a charged tool, the
 * row counts towards the user's plan; {@link #USER} — the user's own key (BYOK), outside the plan.
 */
public enum UsagePayer {
    PLATFORM,
    USER
}
