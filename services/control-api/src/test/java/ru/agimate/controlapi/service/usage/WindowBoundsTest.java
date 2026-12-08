package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Границы скользящего окна")
class WindowBoundsTest {

    @Test
    @DisplayName("10:30 и 5 часов: начало внутри бакета, первый полный — 06:00")
    void startInsideBucket() {
        WindowBounds bounds = WindowBounds.of(
                LocalDateTime.of(2026, 12, 5, 10, 30), Duration.ofHours(5));

        assertEquals(LocalDateTime.of(2026, 12, 5, 5, 30), bounds.start());
        assertEquals(LocalDateTime.of(2026, 12, 5, 6, 0), bounds.firstFullBucket());
        assertEquals(LocalDateTime.of(2026, 12, 5, 9, 0), bounds.currentBucket());
        assertFalse(bounds.aligned());
    }

    @Test
    @DisplayName("11:00 и 5 часов: начало ровно на границе бакета")
    void startOnBucketBoundary() {
        WindowBounds bounds = WindowBounds.of(
                LocalDateTime.of(2026, 12, 5, 11, 0), Duration.ofHours(5));

        assertEquals(LocalDateTime.of(2026, 12, 5, 6, 0), bounds.start());
        assertEquals(LocalDateTime.of(2026, 12, 5, 6, 0), bounds.firstFullBucket());
        assertEquals(LocalDateTime.of(2026, 12, 5, 9, 0), bounds.currentBucket());
        assertTrue(bounds.aligned());
    }

    @Test
    @DisplayName("7 суток: первый полный бакет — граница после начала")
    void weekWindowStartsAtNextBoundary() {
        WindowBounds bounds = WindowBounds.of(
                LocalDateTime.of(2026, 1, 31, 10, 30), UsageWindowKind.WEEK.duration());

        assertEquals(LocalDateTime.of(2026, 1, 24, 10, 30), bounds.start());
        assertEquals(LocalDateTime.of(2026, 1, 24, 12, 0), bounds.firstFullBucket());
        assertEquals(LocalDateTime.of(2026, 1, 31, 9, 0), bounds.currentBucket());
        assertFalse(bounds.aligned());
    }
}
