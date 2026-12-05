package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.UsageCounter;
import ru.agimate.controlapi.database.entities.UsageLog;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;
import ru.agimate.controlapi.database.repositories.UsageQueryRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reports counter buckets whose points or tokens disagree with the journal. Reporting is the whole
 * job: a counter is a cache of the journal, and rewriting it here would hide the bug that produced
 * the drift. The journal is bucketed with {@link UsageBucket}, the same code the meter writes with.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CounterDriftReporter {

    private final UsageCounterRepository counterRepository;
    private final UsageQueryRepository queryRepository;

    /** @return the number of buckets that disagreed with the journal */
    public int report(LocalDateTime from, LocalDateTime to) {
        List<UsageCounter> counters =
                counterRepository.findByBucketStartGreaterThanEqualAndBucketStartLessThan(from, to);
        if (counters.isEmpty()) {
            return 0;
        }
        // The last counter bucket starts before `to` but may carry charges up to `to + SIZE`.
        Map<BucketKey, JournalSum> journal = journalSums(from, to.plus(UsageBucket.SIZE));
        int mismatches = 0;
        for (UsageCounter counter : counters) {
            try {
                JournalSum sum = journal.getOrDefault(BucketKey.of(counter), JournalSum.ZERO);
                if (!sum.matches(counter)) {
                    mismatches++;
                    log.warn("Usage counter {} drift: {} (user {}, bucket {}) holds {} points / {} tokens, "
                                    + "journal has {} / {}",
                            counter.getId(), scope(counter), counter.getUserId(),
                            counter.getBucketStart(), counter.getPoints(), counter.getTokens(),
                            sum.points(), sum.tokens());
                }
            } catch (Exception e) {
                log.warn("Failed to compare usage counter {} with the journal: {}",
                        counter.getId(), e.getClass().getSimpleName());
            }
        }
        return mismatches;
    }

    private Map<BucketKey, JournalSum> journalSums(LocalDateTime from, LocalDateTime to) {
        Map<BucketKey, JournalSum> sums = new HashMap<>();
        for (UsageLog row : queryRepository
                .findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(from, to)) {
            JournalSum sum = new JournalSum(orZero(row.getPoints()), tokens(row));
            sums.merge(BucketKey.of(row), sum, JournalSum::plus);
        }
        return sums;
    }

    private static long tokens(UsageLog row) {
        return (long) row.getInputTokens() + row.getOutputTokens() + orZero(row.getCacheWriteTokens());
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static long orZero(Integer value) {
        return value == null ? 0L : value;
    }

    /** Ids and amounts only; a tool bucket is identified by its tool, an LLM one by provider/purpose. */
    private static String scope(UsageCounter counter) {
        return counter.getResource() == UsageResource.TOOL
                ? counter.getResource() + " " + counter.getConnectorCode() + "." + counter.getToolName()
                : counter.getResource() + " " + counter.getProviderId() + "/" + counter.getModelPurpose();
    }

    /** The natural key of a counter bucket; records hash a nullable component safely. */
    private record BucketKey(
            UUID userId,
            UsageResource resource,
            UUID providerId,
            String modelPurpose,
            String connectorCode,
            String toolName,
            LocalDateTime bucketStart) {

        static BucketKey of(UsageCounter counter) {
            return new BucketKey(counter.getUserId(), counter.getResource(), counter.getProviderId(),
                    counter.getModelPurpose(), counter.getConnectorCode(), counter.getToolName(),
                    counter.getBucketStart());
        }

        static BucketKey of(UsageLog row) {
            return new BucketKey(row.getUserId(), row.getResource(), row.getProviderId(),
                    row.getModelPurpose(), row.getConnectorCode(), row.getToolName(),
                    UsageBucket.startOf(row.getCreatedAt()));
        }
    }

    private record JournalSum(BigDecimal points, long tokens) {

        static final JournalSum ZERO = new JournalSum(BigDecimal.ZERO, 0);

        JournalSum plus(JournalSum other) {
            return new JournalSum(points.add(other.points), tokens + other.tokens);
        }

        /** {@code compareTo}: a numeric column and a SUM agree at any scale. */
        boolean matches(UsageCounter counter) {
            return counter.getPoints().compareTo(points) == 0 && counter.getTokens() == tokens;
        }
    }
}
