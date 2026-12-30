package ru.agimate.controlapi.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ContextPropertiesTest {

    @Test
    @DisplayName("окно меньше потолка не меняется")
    void windowBelowCapStays() {
        assertEquals(128_000, new ContextProperties().effectiveWindow(128_000));
    }

    @Test
    @DisplayName("окно 1M режется потолком 256k")
    void capsHugeWindow() {
        assertEquals(262_144, new ContextProperties().effectiveWindow(1_048_576));
    }

    @Test
    @DisplayName("неизвестное окно остаётся null")
    void unknownStaysNull() {
        assertNull(new ContextProperties().effectiveWindow(null));
    }

    @Test
    @DisplayName("нулевой потолок отключает ограничение")
    void zeroDisablesCap() {
        ContextProperties props = new ContextProperties();
        props.setEffectiveWindowTokens(0);

        assertEquals(1_048_576, props.effectiveWindow(1_048_576));
    }
}
