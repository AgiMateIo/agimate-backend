package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Очки: одно округление на вызов и точность 10^-6")
class PointsTest {

    @Test
    @DisplayName("складывает статьи без промежуточного округления и округляет один раз")
    void roundsOncePerCall() {
        BigDecimal raw = Points.raw(1, new BigDecimal("0.4"))
                .add(Points.raw(1, new BigDecimal("0.4")))
                .add(Points.raw(1, new BigDecimal("0.4")));
        assertEquals(new BigDecimal("0.000001"), Points.of(raw).toBigDecimal());
    }

    @Test
    @DisplayName("складывает очки без пересчёта шкалы: сумма остаётся на шкале слагаемых")
    void addsWithoutRounding() {
        Points sum = new Points(Points.raw(1, new BigDecimal("0.4")))
                .add(new Points(Points.raw(1, new BigDecimal("0.4"))));

        assertEquals(new BigDecimal("0.000000800000"), sum.toBigDecimal(),
                "округление на каждом add превратило бы 0.0000004 в 0 и потеряло сумму");
    }

    @Test
    @DisplayName("1000 токенов по 300 очков за миллион — 0.3 очка")
    void pricesTokens() {
        assertEquals(new BigDecimal("0.300000"),
                Points.tokens(1000, new BigDecimal("300")).toBigDecimal());
    }
}
