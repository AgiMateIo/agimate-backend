package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Скользящее окно: длительность по типу")
class UsageWindowKindTest {

    @Test
    @DisplayName("5 часов")
    void fiveHours() {
        assertEquals(Duration.ofHours(5), UsageWindowKind.FIVE_HOURS.duration());
    }

    @Test
    @DisplayName("7 суток")
    void week() {
        assertEquals(Duration.ofDays(7), UsageWindowKind.WEEK.duration());
    }
}
