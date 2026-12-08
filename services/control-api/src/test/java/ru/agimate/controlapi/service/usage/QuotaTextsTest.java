package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(MockitoExtension.class)
@DisplayName("Тексты отказа по квоте: момент сброса")
class QuotaTextsTest {

    @Nested
    @DisplayName("Сброс в тот же день")
    class SameDay {

        @Test
        @DisplayName("показывает только время")
        void showsTimeOnly() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 9, 8, 0);
            LocalDateTime resetsAt = LocalDateTime.of(2026, 12, 9, 13, 40);

            assertEquals("Обновится в 13:40 UTC.", QuotaTexts.resetMoment(resetsAt, now));
        }
    }

    @Nested
    @DisplayName("Сброс в другой день")
    class AnotherDay {

        @Test
        @DisplayName("показывает дату и время")
        void showsDateAndTime() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 9, 8, 0);
            LocalDateTime resetsAt = LocalDateTime.of(2026, 12, 10, 13, 40);

            assertEquals("Обновится 10 декабря, 13:40 UTC.", QuotaTexts.resetMoment(resetsAt, now));
        }
    }

    @Nested
    @DisplayName("Сброс через пять минут после полуночи следующего дня")
    class NextDayMidnight {

        @Test
        @DisplayName("показывает дату и время")
        void showsDateAndTime() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 9, 23, 30);
            LocalDateTime resetsAt = LocalDateTime.of(2026, 12, 10, 0, 5);

            assertEquals("Обновится 10 декабря, 00:05 UTC.", QuotaTexts.resetMoment(resetsAt, now));
        }
    }
}
