package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.enums.SlidingWindow;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Границы скользящего окна")
class WindowBoundsTest {

    @Test
    @DisplayName("10:30 и 3 часа: начало внутри бакета, первый полный — 09:00")
    void startInsideBucket() {
        WindowBounds bounds = WindowBounds.of(
                LocalDateTime.of(2026, 12, 5, 10, 30), Duration.ofHours(3));

        assertEquals(LocalDateTime.of(2026, 12, 5, 7, 30), bounds.start());
        assertEquals(LocalDateTime.of(2026, 12, 5, 9, 0), bounds.firstFullBucket());
        assertEquals(LocalDateTime.of(2026, 12, 5, 9, 0), bounds.currentBucket());
        assertFalse(bounds.aligned());
    }

    @Test
    @DisplayName("12:00 и 3 часа: начало ровно на границе бакета")
    void startOnBucketBoundary() {
        WindowBounds bounds = WindowBounds.of(
                LocalDateTime.of(2026, 12, 5, 12, 0), Duration.ofHours(3));

        assertEquals(LocalDateTime.of(2026, 12, 5, 9, 0), bounds.start());
        assertEquals(LocalDateTime.of(2026, 12, 5, 9, 0), bounds.firstFullBucket());
        assertEquals(LocalDateTime.of(2026, 12, 5, 12, 0), bounds.currentBucket());
        assertTrue(bounds.aligned());
    }

    @Test
    @DisplayName("30 дней: первый полный бакет — граница после начала")
    void monthWindowStartsAtNextBoundary() {
        WindowBounds bounds = WindowBounds.of(
                LocalDateTime.of(2026, 1, 31, 10, 30), SlidingWindow.MONTH.duration());

        assertEquals(LocalDateTime.of(2026, 1, 1, 10, 30), bounds.start());
        assertEquals(LocalDateTime.of(2026, 1, 1, 12, 0), bounds.firstFullBucket());
        assertEquals(LocalDateTime.of(2026, 1, 31, 9, 0), bounds.currentBucket());
        assertFalse(bounds.aligned());
    }
}
