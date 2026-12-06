package ru.agimate.controlapi.database.enums;

import java.time.Duration;

/**
 * Sliding window of a usage total or quota: the window always ends "now", so unlike a calendar
 * window it has no boundary. Two windows cover both jobs: a five-hour burst guard and a weekly
 * budget.
 */
public enum SlidingWindow {

    FIVE_HOURS(Duration.ofHours(5)),
    WEEK(Duration.ofDays(7));

    private final Duration duration;

    SlidingWindow(Duration duration) {
        this.duration = duration;
    }

    public Duration duration() {
        return duration;
    }
}
