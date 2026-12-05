package ru.agimate.controlapi.service.usage;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Bounds of a sliding window {@code [start, now]}. Buckets cover {@code [firstFullBucket,
 * currentBucket)}, so the stretch {@code [start, firstFullBucket)} is read from the journal instead
 * of the bucket table — hence {@link #aligned()}: when the start lands on a bucket boundary, there
 * is no journal tail at all.
 *
 * @param start           {@code now - duration}
 * @param firstFullBucket {@code start} rounded up to a bucket boundary — equal to {@code start} when already aligned
 * @param currentBucket   the bucket of {@code now}, rounded down (the one still filling)
 * @param aligned         whether {@code start} is a bucket boundary
 */
public record WindowBounds(
        LocalDateTime start,
        LocalDateTime firstFullBucket,
        LocalDateTime currentBucket,
        boolean aligned) {

    public static WindowBounds of(LocalDateTime now, Duration duration) {
        LocalDateTime start = now.minus(duration);
        LocalDateTime firstFullBucket = bucketStartOrNext(start);
        return new WindowBounds(start, firstFullBucket, UsageBucket.startOf(now),
                start.equals(firstFullBucket));
    }

    private static LocalDateTime bucketStartOrNext(LocalDateTime time) {
        LocalDateTime bucketStart = UsageBucket.startOf(time);
        return bucketStart.equals(time) ? bucketStart : bucketStart.plus(UsageBucket.SIZE);
    }
}
