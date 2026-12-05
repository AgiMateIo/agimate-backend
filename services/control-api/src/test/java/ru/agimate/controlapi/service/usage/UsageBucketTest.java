package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Бакет: три часа, выровнен на полночь UTC")
class UsageBucketTest {

    @Test
    @DisplayName("размер бакета — три часа")
    void sizeIsThreeHours() {
        assertEquals(Duration.ofHours(3), UsageBucket.SIZE);
    }

    @Test
    @DisplayName("полночь — начало своего бакета")
    void midnightStartsBucket() {
        assertEquals(LocalDateTime.of(2026, 12, 5, 0, 0),
                UsageBucket.startOf(LocalDateTime.of(2026, 12, 5, 0, 0)));
    }

    @Test
    @DisplayName("02:59:59 относится к бакету, начавшемуся в 00:00")
    void lastSecondBeforeBoundaryStaysInBucket() {
        assertEquals(LocalDateTime.of(2026, 12, 5, 0, 0),
                UsageBucket.startOf(LocalDateTime.of(2026, 12, 5, 2, 59, 59)));
    }

    @Test
    @DisplayName("03:00 — начало следующего бакета")
    void boundaryStartsNextBucket() {
        assertEquals(LocalDateTime.of(2026, 12, 5, 3, 0),
                UsageBucket.startOf(LocalDateTime.of(2026, 12, 5, 3, 0)));
    }
}
