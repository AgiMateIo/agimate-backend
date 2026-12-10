package ru.agimate.controlapi.service.activity;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.connectors.core.jobs.JobSchedule;
import ru.agimate.controlapi.database.entities.ConnectorJob;
import ru.agimate.controlapi.database.repositories.ConnectorJobRepository;
import ru.agimate.controlapi.database.repositories.UserActivityRepository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * The authority on who is frozen: reconciles {@code suspended_at} with the plan thresholds and then
 * moves {@code connector_jobs} in and out of the inactivity pause. Set-based except for the resume,
 * where {@code next_run_at} has to be recomputed per row the same way a manual resume does it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class InactivitySweepService {

    private final UserActivityRepository activityRepository;
    private final ConnectorJobRepository jobRepository;

    public SweepCounts sweep(LocalDateTime now) {
        int suspended = activityRepository.suspendInactive(now);
        int restored = activityRepository.restoreActive(now);
        int paused = jobRepository.pauseInactivity(now);

        List<ConnectorJob> toResume = jobRepository.findInactivityPausedToResume();
        int resumed = 0;
        for (ConnectorJob job : toResume) {
            LocalDateTime nextRunAt;
            try {
                nextRunAt = JobSchedule.nextAfterResume(job.getType(), job.getConfig(),
                        job.getNextRunAt(), now);
            } catch (RuntimeException e) {
                // Only the computation: a repository failure inside the transaction poisons it
                // either way, while one malformed stored cron must not block everyone else.
                log.warn("Skipping job {} — bad schedule: {}", job.getId(),
                        e.getClass().getSimpleName());
                continue;
            }
            resumed += jobRepository.resumeInactivity(job.getId(), nextRunAt, now);
        }

        return new SweepCounts(suspended, restored, paused, resumed);
    }

    /** Accounts frozen/unfrozen and jobs paused/resumed by one sweep. */
    public record SweepCounts(int suspended, int restored, int paused, int resumed) {
    }
}
