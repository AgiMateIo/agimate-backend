package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

/**
 * Hourly upkeep of usage accounting: recover charges the meter never got to write, report counters
 * that drifted from the journal, then drop counters past retention. Each phase has its own
 * try/catch — an idle database must not also stop the sweep.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UsageReconciliationTask {

    static final Duration RECOVERY_WINDOW = Duration.ofHours(24);
    static final int RECOVERY_LIMIT = 500;

    private final ToolChargeRecoveryService recoveryService;
    private final CounterDriftReporter driftReporter;
    private final UsageCleanupService cleanupService;
    private final UsageProperties properties;
    private final Clock clock;

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 300_000)
    public void reconcile() {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime from = now.minus(RECOVERY_WINDOW);

        try {
            int charged = recoveryService.recover(from, RECOVERY_LIMIT);
            if (charged > 0) {
                log.info("Recovered {} missing tool charge(s)", charged);
            }
        } catch (Exception e) {
            // Ids and classes only: a JDBC message can carry SQL and its parameters.
            log.warn("Usage charge recovery failed: {}", e.getClass().getSimpleName());
        }

        try {
            int mismatches = driftReporter.report(from, now);
            if (mismatches > 0) {
                log.warn("{} usage counter bucket(s) drifted from the journal", mismatches);
            }
        } catch (Exception e) {
            log.warn("Usage counter drift report failed: {}", e.getClass().getSimpleName());
        }

        try {
            int purged = cleanupService.purge(now.minusDays(properties.getCounterRetentionDays()));
            if (purged > 0) {
                log.info("Purged {} expired usage counter bucket(s)", purged);
            }
        } catch (Exception e) {
            log.warn("Usage counter purge failed: {}", e.getClass().getSimpleName());
        }
    }
}
