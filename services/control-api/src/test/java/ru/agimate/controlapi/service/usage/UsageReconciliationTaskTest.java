package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageReconciliationTask: три фазы на одном расписании, сбой одной не глушит другие")
class UsageReconciliationTaskTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 10, 0);
    private static final ZoneOffset UTC = ZoneOffset.UTC;

    @Mock
    private ToolChargeRecoveryService recoveryService;
    @Mock
    private CounterDriftReporter driftReporter;
    @Mock
    private UsageCleanupService cleanupService;

    private UsageProperties properties;
    private UsageReconciliationTask task;

    @BeforeEach
    void setUp() {
        properties = new UsageProperties();
        properties.setCounterRetentionDays(90);
        task = new UsageReconciliationTask(recoveryService, driftReporter, cleanupService, properties,
                Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    @Nested
    @DisplayName("окна")
    class Windows {

        @Test
        @DisplayName("восстановление и дрейф — последние 24 часа, уборка — по сроку хранения")
        void eachPhaseGetsItsWindow() {
            task.reconcile();

            verify(recoveryService).recover(NOW.minusHours(24), UsageReconciliationTask.RECOVERY_LIMIT);
            verify(driftReporter).report(NOW.minusHours(24), NOW);
            verify(cleanupService).purge(NOW.minusDays(90));
        }

        @Test
        @DisplayName("порог хранения ниже окна месячной квоты поднимается до 31 дня")
        void retentionIsClampedToTheLongestWindow() {
            properties.setCounterRetentionDays(30);

            task.reconcile();

            verify(cleanupService).purge(NOW.minusDays(UsageProperties.MIN_COUNTER_RETENTION_DAYS));
        }
    }

    @Nested
    @DisplayName("изоляция фаз")
    class PhaseIsolation {

        @Test
        @DisplayName("сбой восстановления не отменяет дрейф и уборку")
        void recoveryFailureDoesNotStopTheRest() {
            when(recoveryService.recover(any(), anyInt()))
                    .thenThrow(new IllegalStateException("db down"));

            task.reconcile();

            verify(driftReporter).report(any(), any());
            verify(cleanupService).purge(any());
        }

        @Test
        @DisplayName("сбой дрейфа не отменяет уборку")
        void driftFailureDoesNotStopThePurge() {
            when(driftReporter.report(any(), any())).thenThrow(new IllegalStateException("db down"));

            task.reconcile();

            verify(recoveryService).recover(any(), anyInt());
            verify(cleanupService).purge(any());
        }

        @Test
        @DisplayName("сбой уборки не выходит из задачи")
        void purgeFailureIsContained() {
            when(cleanupService.purge(any())).thenThrow(new IllegalStateException("db down"));

            task.reconcile();

            verify(recoveryService).recover(any(), anyInt());
            verify(driftReporter).report(any(), any());
        }
    }
}
