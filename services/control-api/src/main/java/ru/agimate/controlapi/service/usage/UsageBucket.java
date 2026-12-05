package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.SlidingWindow;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * The 3-hour bucket a usage counter is accumulated into, aligned to midnight UTC. Every window sum
 * reads whole buckets and adds the exact journal tail, so the bucket and the window share one
 * alignment.
 */
public final class UsageBucket {

    public static final Duration SIZE = SlidingWindow.THREE_HOURS.duration();

    private UsageBucket() {
    }

    /** Start of the bucket {@code time} falls into. */
    public static LocalDateTime startOf(LocalDateTime time) {
        int hours = (int) SIZE.toHours();
        return time.withHour(time.getHour() - time.getHour() % hours)
                .withMinute(0)
                .withSecond(0)
                .withNano(0);
    }
}
