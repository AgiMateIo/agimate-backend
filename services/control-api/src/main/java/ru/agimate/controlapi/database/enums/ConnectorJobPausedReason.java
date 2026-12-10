package ru.agimate.controlapi.database.enums;

/**
 * Who paused a {@code connector_jobs} row — the owner through the manage API, or the platform's
 * inactivity sweep. Only an {@link #INACTIVITY} pause is lifted by a sweep, so the two must not be
 * confused in either direction.
 */
public enum ConnectorJobPausedReason {
    USER,
    INACTIVITY
}
