package ru.agimate.controlapi.database.enums;

import java.time.Duration;

/**
 * Kind of a usage window, by duration. Two windows cover both jobs: a five-hour burst guard and a
 * weekly budget.
 */
public enum UsageWindowKind {

    FIVE_HOURS(Duration.ofHours(5)),
    WEEK(Duration.ofDays(7));

    private final Duration duration;

    UsageWindowKind(Duration duration) {
        this.duration = duration;
    }

    public Duration duration() {
        return duration;
    }
}
