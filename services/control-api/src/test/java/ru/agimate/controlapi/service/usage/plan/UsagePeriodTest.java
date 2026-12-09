package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsagePeriod: период аналитики")
class UsagePeriodTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 10, 12, 0);
    private static final Duration MAX = Duration.ofDays(366);

    @Test
    @DisplayName("оба конца не заданы — последние 30 суток")
    void defaultsBoth() {
        UsagePeriod period = UsagePeriod.resolve(null, null, NOW, MAX);
        assertEquals(NOW.minusDays(30), period.from());
        assertEquals(NOW, period.to());
    }

    @Test
    @DisplayName("задан только конец — начало на 30 суток раньше")
    void defaultsFrom() {
        LocalDateTime to = LocalDateTime.of(2026, 12, 1, 0, 0);
        UsagePeriod period = UsagePeriod.resolve(null, to, NOW, MAX);
        assertEquals(to.minusDays(30), period.from());
        assertEquals(to, period.to());
    }

    @Test
    @DisplayName("задано только начало — конец сейчас")
    void defaultsTo() {
        LocalDateTime from = LocalDateTime.of(2026, 11, 1, 0, 0);
        UsagePeriod period = UsagePeriod.resolve(from, null, NOW, MAX);
        assertEquals(from, period.from());
        assertEquals(NOW, period.to());
    }

    @Test
    @DisplayName("перевёрнутый период — 400")
    void reversed() {
        assertThrows(BadRequestStatusException.class,
                () -> UsagePeriod.resolve(NOW, NOW.minusHours(1), NOW, MAX));
    }

    @Test
    @DisplayName("пустой период — 400")
    void empty() {
        assertThrows(BadRequestStatusException.class,
                () -> UsagePeriod.resolve(NOW, NOW, NOW, MAX));
    }

    @Test
    @DisplayName("период на границе допустим")
    void atMaximum() {
        UsagePeriod period = UsagePeriod.resolve(NOW.minus(MAX), NOW, NOW, MAX);
        assertEquals(NOW, period.to());
    }

    @Test
    @DisplayName("период длиннее границы — 400")
    void tooLong() {
        assertThrows(BadRequestStatusException.class,
                () -> UsagePeriod.resolve(NOW.minus(MAX).minusSeconds(1), NOW, NOW, MAX));
    }
}
