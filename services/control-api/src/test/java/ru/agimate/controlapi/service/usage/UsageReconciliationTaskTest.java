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
@DisplayName("UsageReconciliationTask: две фазы на одном расписании, сбой одной не глушит другую")
class UsageReconciliationTaskTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 10, 0);
    private static final ZoneOffset UTC = ZoneOffset.UTC;

    @Mock
    private ToolChargeRecoveryService recoveryService;
    @Mock
    private UsageDriftReporter driftReporter;

    private UsageReconciliationTask task;

    @BeforeEach
    void setUp() {
        task = new UsageReconciliationTask(recoveryService, driftReporter,
                Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    @Nested
    @DisplayName("окна")
    class Windows {

        @Test
        @DisplayName("восстановление и сверка — последние 24 часа")
        void eachPhaseGetsItsWindow() {
            task.reconcile();

            verify(recoveryService).recover(NOW.minusHours(24), UsageReconciliationTask.RECOVERY_LIMIT);
            verify(driftReporter).report(NOW.minusHours(24), NOW);
        }
    }

    @Nested
    @DisplayName("изоляция фаз")
    class PhaseIsolation {

        @Test
        @DisplayName("сбой восстановления не отменяет сверку")
        void recoveryFailureDoesNotStopDrift() {
            when(recoveryService.recover(any(), anyInt()))
                    .thenThrow(new IllegalStateException("db down"));

            task.reconcile();

            verify(driftReporter).report(any(), any());
        }

        @Test
        @DisplayName("сбой сверки не выходит из задачи")
        void driftFailureIsContained() {
            when(driftReporter.report(any(), any())).thenThrow(new IllegalStateException("db down"));

            task.reconcile();

            verify(recoveryService).recover(any(), anyInt());
        }
    }
}
