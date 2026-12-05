package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.enums.SlidingWindow;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Скользящее окно: длительность по типу")
class SlidingWindowTest {

    @Test
    @DisplayName("3 часа")
    void threeHours() {
        assertEquals(Duration.ofHours(3), SlidingWindow.THREE_HOURS.duration());
    }

    @Test
    @DisplayName("24 часа")
    void day() {
        assertEquals(Duration.ofHours(24), SlidingWindow.DAY.duration());
    }

    @Test
    @DisplayName("7 суток")
    void week() {
        assertEquals(Duration.ofDays(7), SlidingWindow.WEEK.duration());
    }

    @Test
    @DisplayName("30 суток")
    void month() {
        assertEquals(Duration.ofDays(30), SlidingWindow.MONTH.duration());
    }
}
