package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("MoneyToPoints: рубли в очки по курсу, одно округление")
class MoneyToPointsTest {

    private UsageProperties properties;
    private MoneyToPoints converter;

    @BeforeEach
    void setUp() {
        properties = new UsageProperties();
        properties.setRubPerUsd(new BigDecimal("100"));
        converter = new MoneyToPoints(properties);
    }

    @Test
    @DisplayName("100 рублей по курсу 100 — это 100 очков")
    void convertsRublesToPoints() {
        assertEquals(new BigDecimal("100.000000"),
                converter.reported(new BigDecimal("100")).orElseThrow().toBigDecimal());
    }

    @Test
    @DisplayName("неделящийся курс округляется один раз до 10^-6 по HALF_UP")
    void roundsHalfUpAtSixDigits() {
        properties.setRubPerUsd(new BigDecimal("7"));

        assertEquals(new BigDecimal("42.857143"),
                converter.reported(new BigDecimal("3.000000")).orElseThrow().toBigDecimal());
    }

    @Test
    @DisplayName("ровно половина на седьмом знаке округляется вверх, а не к чётному")
    void halfUpTieRoundsAwayFromZero() {
        // 1 ₽ × 100 / 200 000 000 = 0.0000005 — ровно половина на границе 10^-6.
        properties.setRubPerUsd(new BigDecimal("200000000"));

        assertEquals(new BigDecimal("0.000001"),
                converter.reported(BigDecimal.ONE).orElseThrow().toBigDecimal());
    }

    @Test
    @DisplayName("нет суммы — пустой результат")
    void emptyWhenCostMissing() {
        assertTrue(converter.reported(null).isEmpty());
    }

    @Test
    @DisplayName("курс не задан или неположителен — пустой результат")
    void emptyWhenRateUnusable() {
        properties.setRubPerUsd(null);
        assertTrue(converter.reported(BigDecimal.ONE).isEmpty());

        properties.setRubPerUsd(BigDecimal.ZERO);
        assertTrue(converter.reported(BigDecimal.ONE).isEmpty());

        properties.setRubPerUsd(new BigDecimal("-100"));
        assertTrue(converter.reported(BigDecimal.ONE).isEmpty());
    }
}
