package ru.agimate.controlapi.database.enums;

/**
 * Why a usage window was reset: {@link #PURCHASE} — the user bought a reset, {@link #SUPPORT} —
 * issued by support, {@link #UPGRADE} — a plan upgrade, {@link #ADMIN} — issued by an administrator.
 */
public enum ResetReason {
    PURCHASE,
    SUPPORT,
    UPGRADE,
    ADMIN
}
