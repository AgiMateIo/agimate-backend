package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.enums.SlidingWindow;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Скользящее окно: длительность по типу")
class SlidingWindowTest {

    @Test
    @DisplayName("5 часов")
    void fiveHours() {
        assertEquals(Duration.ofHours(5), SlidingWindow.FIVE_HOURS.duration());
    }

    @Test
    @DisplayName("7 суток")
    void week() {
        assertEquals(Duration.ofDays(7), SlidingWindow.WEEK.duration());
    }
}
