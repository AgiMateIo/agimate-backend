package ru.agimate.controlapi.service.activity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.ConnectorJob;
import ru.agimate.controlapi.database.enums.ConnectorJobKind;
import ru.agimate.controlapi.database.enums.ConnectorJobPausedReason;
import ru.agimate.controlapi.database.enums.ConnectorJobStatus;
import ru.agimate.controlapi.database.enums.ConnectorJobType;
import ru.agimate.controlapi.database.repositories.ConnectorJobRepository;
import ru.agimate.controlapi.database.repositories.UserActivityRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("InactivitySweepService")
class InactivitySweepServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 10, 12, 0);
    private static final UUID PERIODIC_ID = UUID.randomUUID();
    private static final UUID CRON_ID = UUID.randomUUID();
    private static final UUID ONETIME_ID = UUID.randomUUID();

    @Mock
    private UserActivityRepository activityRepository;
    @Mock
    private ConnectorJobRepository jobRepository;
    @InjectMocks
    private InactivitySweepService service;

    @Test
    @DisplayName("снимает и ставит заморозку, паузит задачи и отдаёт счётчики")
    void orchestrates() {
        when(activityRepository.suspendInactive(NOW)).thenReturn(2);
        when(activityRepository.restoreActive(NOW)).thenReturn(1);
        when(jobRepository.pauseInactivity(NOW)).thenReturn(3);
        when(jobRepository.findInactivityPausedToResume()).thenReturn(List.of());

        InactivitySweepService.SweepCounts counts = service.sweep(NOW);

        assertEquals(new InactivitySweepService.SweepCounts(2, 1, 3, 0), counts);
        InOrder order = inOrder(activityRepository, jobRepository);
        order.verify(activityRepository).suspendInactive(NOW);
        order.verify(activityRepository).restoreActive(NOW);
        order.verify(jobRepository).pauseInactivity(NOW);
    }

    @Test
    @DisplayName("возобновление считает next_run_at по типу задачи")
    void resumesWithComputedNextRun() {
        ConnectorJob periodic = job(PERIODIC_ID, ConnectorJobType.PERIODIC, Map.of("intervalSeconds", 60));
        ConnectorJob cron = job(CRON_ID, ConnectorJobType.CRON, Map.of("cron", "0 0 12 * * *", "zone", "UTC"));
        ConnectorJob onetime = job(ONETIME_ID, ConnectorJobType.ONETIME, Map.of());
        when(jobRepository.findInactivityPausedToResume())
                .thenReturn(List.of(periodic, cron, onetime));
        when(jobRepository.resumeInactivity(any(), any(), any())).thenReturn(1);

        InactivitySweepService.SweepCounts counts = service.sweep(NOW);

        verify(jobRepository).resumeInactivity(PERIODIC_ID, NOW.plusSeconds(60), NOW);
        verify(jobRepository).resumeInactivity(CRON_ID, LocalDateTime.of(2026, 12, 11, 12, 0), NOW);
        verify(jobRepository).resumeInactivity(ONETIME_ID, NOW.plusHours(3), NOW);
        assertEquals(3, counts.resumed());
    }

    @Test
    @DisplayName("строку уже возобновили вручную — счётчик не растёт")
    void resumeCountsOnlyTouchedRows() {
        when(jobRepository.findInactivityPausedToResume())
                .thenReturn(List.of(job(PERIODIC_ID, ConnectorJobType.PERIODIC, Map.of("intervalSeconds", 60))));
        when(jobRepository.resumeInactivity(any(), any(), any())).thenReturn(0);

        InactivitySweepService.SweepCounts counts = service.sweep(NOW);

        assertEquals(0, counts.resumed());
    }

    @Test
    @DisplayName("сломанное cron-выражение пропускает строку, не срывая свип")
    void skipsBadSchedule() {
        ConnectorJob bad = job(CRON_ID, ConnectorJobType.CRON, Map.of("cron", "not a cron"));
        ConnectorJob good = job(PERIODIC_ID, ConnectorJobType.PERIODIC, Map.of("intervalSeconds", 60));
        when(jobRepository.findInactivityPausedToResume()).thenReturn(List.of(bad, good));
        when(jobRepository.resumeInactivity(any(), any(), any())).thenReturn(1);

        InactivitySweepService.SweepCounts counts = service.sweep(NOW);

        verify(jobRepository, never()).resumeInactivity(eq(CRON_ID), any(), any());
        verify(jobRepository).resumeInactivity(PERIODIC_ID, NOW.plusSeconds(60), NOW);
        assertEquals(1, counts.resumed());
    }

    private static ConnectorJob job(UUID id, ConnectorJobType type, Map<String, Object> config) {
        return ConnectorJob.builder().id(id).userId(UUID.randomUUID())
                .connectorCode("time").name("fire").kind(ConnectorJobKind.AGENT)
                .type(type).config(config).status(ConnectorJobStatus.PENDING)
                .pausedAt(NOW.minusDays(1))
                .pausedReason(ConnectorJobPausedReason.INACTIVITY)
                .nextRunAt(NOW.plusHours(3)).timeoutSeconds(60).build();
    }
}
