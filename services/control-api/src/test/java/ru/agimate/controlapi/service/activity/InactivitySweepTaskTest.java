package ru.agimate.controlapi.service.activity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("InactivitySweepTask")
class InactivitySweepTaskTest {

    @Mock
    private InactivitySweepService sweepService;

    @Test
    @DisplayName("сбой свипа не выходит из задачи")
    void sweepFailureIsSwallowed() {
        when(sweepService.sweep(any())).thenThrow(new RuntimeException("db down"));
        InactivitySweepTask task = new InactivitySweepTask(sweepService, Clock.systemUTC());
        assertDoesNotThrow(task::sweep);
    }

    @Test
    @DisplayName("свип получает текущее время часов")
    void sweepsWithClockNow() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-10T12:00:00Z"), ZoneOffset.UTC);
        when(sweepService.sweep(any())).thenReturn(new InactivitySweepService.SweepCounts(0, 0, 0, 0));

        new InactivitySweepTask(sweepService, clock).sweep();

        verify(sweepService).sweep(LocalDateTime.of(2026, 12, 10, 12, 0));
    }
}
