package ru.agimate.controlapi.service.activity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserActivityTracker")
class UserActivityTrackerTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();

    @Mock
    private UserActivityService activityService;
    @InjectMocks
    private UserActivityTracker tracker;

    @Test
    @DisplayName("до flush в базу ничего не пишется")
    void nothingWrittenBeforeFlush() {
        tracker.touch(USER);
        verifyNoInteractions(activityService);
    }

    @Test
    @DisplayName("flush пишет пачку один раз и очищает накопленное")
    void flushWritesOnce() {
        tracker.touch(USER);
        tracker.touch(OTHER);
        tracker.touch(USER);

        tracker.flush();
        tracker.flush();

        ArgumentCaptor<UUID[]> ids = ArgumentCaptor.forClass(UUID[].class);
        ArgumentCaptor<LocalDateTime[]> times = ArgumentCaptor.forClass(LocalDateTime[].class);
        verify(activityService, times(1)).touchAll(ids.capture(), times.capture(), any());
        assertEquals(2, ids.getValue().length);
        assertEquals(2, times.getValue().length);
    }

    @Test
    @DisplayName("сбой записи не выходит наружу")
    void flushSwallowsFailure() {
        doThrow(new RuntimeException("db down")).when(activityService).touchAll(any(), any(), any());
        tracker.touch(USER);
        assertDoesNotThrow(tracker::flush);
    }
}
