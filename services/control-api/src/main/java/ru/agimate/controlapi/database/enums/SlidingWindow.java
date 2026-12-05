package ru.agimate.controlapi.database.enums;

import java.time.Duration;

/**
 * Sliding window of a usage total or quota: the window always ends "now", so unlike {@link
 * UsageWindow} it has no calendar boundary. Units are fixed (a month is 30 days) to keep the sum
 * reproducible from the buckets it reads.
 */
public enum SlidingWindow {

    THREE_HOURS(Duration.ofHours(3)),
    DAY(Duration.ofHours(24)),
    WEEK(Duration.ofDays(7)),
    MONTH(Duration.ofDays(30));

    private final Duration duration;

    SlidingWindow(Duration duration) {
        this.duration = duration;
    }

    public Duration duration() {
        return duration;
    }
}
