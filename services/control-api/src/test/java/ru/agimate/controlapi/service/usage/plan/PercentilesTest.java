package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Percentiles: распределение очков")
class PercentilesTest {

    private static BigDecimal value(String text) {
        return new BigDecimal(text);
    }

    private static List<BigDecimal> sample(String... values) {
        return Arrays.stream(values).map(BigDecimal::new).toList();
    }

    @Test
    @DisplayName("пустая выборка — нули и ноль пользователей")
    void empty() {
        Percentiles result = Percentiles.of(List.of());
        assertEquals(0, result.users());
        assertEquals(0, result.mean().compareTo(BigDecimal.ZERO));
        assertEquals(0, result.max().compareTo(BigDecimal.ZERO));
    }

    @Test
    @DisplayName("одно значение — все величины равны ему")
    void single() {
        Percentiles result = Percentiles.of(sample("7"));
        assertEquals(1, result.users());
        assertEquals(0, result.mean().compareTo(value("7")));
        assertEquals(0, result.p50().compareTo(value("7")));
        assertEquals(0, result.p99().compareTo(value("7")));
        assertEquals(0, result.max().compareTo(value("7")));
    }

    @Test
    @DisplayName("среднее имеет масштаб шесть")
    void meanScale() {
        Percentiles result = Percentiles.of(sample("1", "2"));
        assertEquals(new BigDecimal("1.500000"), result.mean());
    }

    @Test
    @DisplayName("медиана чётной выборки — нижний из двух средних")
    void medianEven() {
        Percentiles result = Percentiles.of(sample("1", "2", "3", "4"));
        assertEquals(0, result.p50().compareTo(value("2")));
    }

    @Test
    @DisplayName("p99 малой выборки — максимум")
    void p99Small() {
        Percentiles result = Percentiles.of(sample("1", "2", "3", "4", "5", "6", "7", "8", "9", "10"));
        assertEquals(0, result.p99().compareTo(value("10")));
    }

    @Test
    @DisplayName("порядок входа не важен")
    void unsortedInput() {
        Percentiles result = Percentiles.of(sample("9", "1", "5"));
        assertEquals(0, result.p50().compareTo(value("5")));
    }
}
