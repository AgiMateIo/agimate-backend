package ru.agimate.controlapi.service.usage;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Bounds of a sliding window {@code [start, now]}: whole buckets {@code [firstFullBucket,
 * currentBucket]} plus the journal tail {@code [start, firstFullBucket)}. The current bucket is read
 * inclusively — {@code UsageMeter} upserts it in the same transaction as the journal row, so it is
 * exact through {@code now}; when it equals {@code firstFullBucket}, the bucket alone covers the
 * window. {@link #aligned()} marks an empty tail.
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
