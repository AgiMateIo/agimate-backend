package ru.agimate.controlapi.service.activity;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * Ten-minute tick over the sweep. The catch lives here rather than inside the transactional service:
 * an exception caught within the transaction would still mark it rollback-only.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InactivitySweepTask {

    private final InactivitySweepService sweepService;
    private final Clock clock;

    @Scheduled(fixedDelay = 600_000, initialDelay = 60_000)
    public void sweep() {
        try {
            InactivitySweepService.SweepCounts counts = sweepService.sweep(LocalDateTime.now(clock));
            if (counts.suspended() + counts.restored() + counts.paused() + counts.resumed() > 0) {
                log.info("Inactivity sweep: {} suspended, {} restored, {} jobs paused, {} resumed",
                        counts.suspended(), counts.restored(), counts.paused(), counts.resumed());
            }
        } catch (Exception e) {
            // Ids and classes only: a JDBC message can carry SQL and its parameters.
            log.warn("Inactivity sweep failed: {}", e.getClass().getSimpleName());
        }
    }
}
