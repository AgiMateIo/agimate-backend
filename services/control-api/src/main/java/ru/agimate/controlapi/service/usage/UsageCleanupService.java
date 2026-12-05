package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;

import java.time.LocalDateTime;

/**
 * Drops counter buckets past the retention window. The journal is the source of truth and carries
 * its own retention; a counter older than {@code app.usage.counter-retention-days} is only a cache
 * that no sliding window reaches any more.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageCleanupService {

    /** One statement's worth of rows: the sweep is bounded per batch, not per retention window. */
    static final int BATCH_SIZE = 1000;

    private final UsageCounterRepository counterRepository;

    /** @return the number of buckets removed */
    @Transactional
    public int purge(LocalDateTime cutoff) {
        int deleted = 0;
        int batch;
        do {
            batch = counterRepository.deleteOldBuckets(cutoff, BATCH_SIZE);
            deleted += batch;
        } while (batch == BATCH_SIZE);
        return deleted;
    }
}
