package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageWindow;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Окно квоты: старые DAY/MONTH маппятся на скользящее окно")
class QuotaWindowTypeTest {

    @Test
    @DisplayName("DAY → 24 часа, MONTH → 30 суток")
    void legacyWindowsKeepTheirDurations() {
        assertEquals(Duration.ofHours(24),
                SlidingWindow.valueOf(UsageWindow.DAY.name()).duration());
        assertEquals(Duration.ofDays(30),
                SlidingWindow.valueOf(UsageWindow.MONTH.name()).duration());
    }

    @Test
    @DisplayName("у каждого старого окна есть одноимённое скользящее")
    void everyLegacyWindowResolvesByName() {
        for (UsageWindow window : UsageWindow.values()) {
            assertEquals(window.name(), SlidingWindow.valueOf(window.name()).name());
        }
    }

    @Test
    @DisplayName("скользящее окно знает три часа и неделю, которых не было в календаре")
    void slidingAddsWindows() {
        assertEquals(Duration.ofHours(3), SlidingWindow.THREE_HOURS.duration());
        assertEquals(Duration.ofDays(7), SlidingWindow.WEEK.duration());
    }
}
