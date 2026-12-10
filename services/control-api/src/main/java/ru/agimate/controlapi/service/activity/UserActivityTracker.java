package ru.agimate.controlapi.service.activity;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Collects activity marks from the JWT filter in memory and writes one upsert per flush, so a
 * request never waits on the database. Minutes lost on a failed flush are irrelevant to a threshold
 * measured in days, so the loss is absorbed — but a persistent failure would stop activity from
 * advancing and freeze everyone at the threshold, which is why it escalates after a few rounds.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserActivityTracker {

    private final UserActivityService activityService;
    private final ConcurrentHashMap<UUID, LocalDateTime> pending = new ConcurrentHashMap<>();
    private int consecutiveFailures;

    public void touch(UUID userId) {
        pending.merge(userId, LocalDateTime.now(),
                (current, fresh) -> current.isAfter(fresh) ? current : fresh);
    }

    @Scheduled(fixedDelay = 60_000)
    public void flush() {
        if (pending.isEmpty()) {
            return;
        }

        List<UUID> ids = new ArrayList<>();
        List<LocalDateTime> times = new ArrayList<>();
        // remove(key, value) keeps a mark that a concurrent touch replaced: it goes in the next batch.
        pending.forEach((userId, time) -> {
            if (pending.remove(userId, time)) {
                ids.add(userId);
                times.add(time);
            }
        });

        try {
            activityService.touchAll(ids.toArray(UUID[]::new), times.toArray(LocalDateTime[]::new),
                    LocalDateTime.now());
            consecutiveFailures = 0;
        } catch (RuntimeException e) {
            consecutiveFailures++;
            // A failure that repeats means activity never advances, silently freezing every user at the threshold.
            if (consecutiveFailures < 3) {
                log.warn("User activity flush failed: {}", e.getClass().getSimpleName());
            } else {
                log.error("User activity flush failed: {}", e.getClass().getSimpleName());
            }
        }
    }
}
