package ru.agimate.controlapi.service.llm.discovery;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Провайдеры вроде OpenRouter кладут цену в {@code raw_metadata.pricing} в USD за один токен.
 * Точки — центы, поэтому перевод в «очки за миллион токенов» — это ×10^8, и ошибка на порядок
 * здесь означала бы счёт в тысячу раз мимо.
 */
@DisplayName("PricingParser — цена из raw_metadata провайдера")
class PricingParserTest {

    private static Map<String, Object> raw(Map<String, ?> pricing) {
        return Map.of("pricing", pricing);
    }

    @Nested
    @DisplayName("форма OpenRouter")
    class OpenRouterShape {

        @Test
        @DisplayName("USD за токен ×10^8 → очки за миллион токенов")
        void convertsUsdPerTokenToPointsPerMillion() {
            Optional<PricingParser.PriceRates> parsed = PricingParser.parse(raw(Map.of(
                    "prompt", "0.000003",
                    "completion", "0.000015",
                    "input_cache_read", "0.0000003",
                    "input_cache_write", "0.00000375",
                    "request", "0.02")));

            PricingParser.PriceRates rates = parsed.orElseThrow();
            assertEquals(new BigDecimal("300.000000"), rates.inputPointsPerMtok());
            assertEquals(new BigDecimal("1500.000000"), rates.outputPointsPerMtok());
            assertEquals(new BigDecimal("30.000000"), rates.cacheReadPointsPerMtok());
            assertEquals(new BigDecimal("375.000000"), rates.cacheWritePointsPerMtok());
            assertEquals(new BigDecimal("2.000000"), rates.callPoints());
        }

        @Test
        @DisplayName("числовые значения читаются так же, как строковые")
        void acceptsNumericValues() {
            PricingParser.PriceRates rates = PricingParser.parse(raw(Map.of("prompt", 0.000003)))
                    .orElseThrow();

            assertEquals(new BigDecimal("300.000000"), rates.inputPointsPerMtok());
        }
    }

    @Nested
    @DisplayName("альтернативные имена ключей")
    class AlternativeKeys {

        @Test
        @DisplayName("input/output/cache_read/cache_write — те же поля")
        void readsGenericNames() {
            PricingParser.PriceRates rates = PricingParser.parse(raw(Map.of(
                    "input", "0.000003",
                    "output", "0.000015",
                    "cache_read", "0.0000003",
                    "cache_write", "0.00000375"))).orElseThrow();

            assertEquals(new BigDecimal("300.000000"), rates.inputPointsPerMtok());
            assertEquals(new BigDecimal("1500.000000"), rates.outputPointsPerMtok());
            assertEquals(new BigDecimal("30.000000"), rates.cacheReadPointsPerMtok());
            assertEquals(new BigDecimal("375.000000"), rates.cacheWritePointsPerMtok());
        }
    }

    @Nested
    @DisplayName("неполные и битые данные")
    class IncompleteData {

        @Test
        @DisplayName("только входная цена — остальные классы null, а не ноль")
        void partialPricingKeepsUnknownClassesNull() {
            PricingParser.PriceRates rates = PricingParser.parse(raw(Map.of("prompt", "0.000003")))
                    .orElseThrow();

            assertEquals(new BigDecimal("300.000000"), rates.inputPointsPerMtok());
            assertNull(rates.outputPointsPerMtok());
            assertNull(rates.cacheReadPointsPerMtok());
            assertNull(rates.cacheWritePointsPerMtok());
            assertNull(rates.callPoints());
        }

        @Test
        @DisplayName("битое значение пропускается, годное рядом — читается")
        void ignoresUnparseableValue() {
            PricingParser.PriceRates rates = PricingParser.parse(raw(Map.of(
                    "prompt", "not-a-number",
                    "completion", "0.000015"))).orElseThrow();

            assertNull(rates.inputPointsPerMtok());
            assertEquals(new BigDecimal("1500.000000"), rates.outputPointsPerMtok());
        }

        @Test
        @DisplayName("ни одного годного значения → empty")
        void noUsableValue() {
            assertTrue(PricingParser.parse(raw(Map.of("prompt", "abc"))).isEmpty());
            assertTrue(PricingParser.parse(raw(Map.of())).isEmpty());
        }

        @Test
        @DisplayName("нет pricing или это не объект → empty")
        void missingOrMalformedPricing() {
            assertTrue(PricingParser.parse(null).isEmpty());
            assertTrue(PricingParser.parse(Map.of()).isEmpty());
            assertTrue(PricingParser.parse(Map.of("pricing", "0.000003")).isEmpty());
        }

        @Test
        @DisplayName("null в ключе пропускается")
        void nullValueIsSkipped() {
            Map<String, Object> pricing = new HashMap<>();
            pricing.put("prompt", null);
            pricing.put("completion", "0.000015");

            PricingParser.PriceRates rates = PricingParser.parse(raw(pricing)).orElseThrow();

            assertNull(rates.inputPointsPerMtok());
            assertEquals(new BigDecimal("1500.000000"), rates.outputPointsPerMtok());
        }

        @Test
        @DisplayName("отрицательная ставка — unknown, а не отрицательный счёт")
        void negativeRateIsRejected() {
            assertTrue(PricingParser.parse(raw(Map.of("prompt", "-0.000003"))).isEmpty());
        }

        @Test
        @DisplayName("бесконечность и переполнение не роняют разбор — ставка unknown")
        void nonFiniteAndOverflowingNumbersAreRejected() {
            assertTrue(PricingParser.parse(raw(Map.of("prompt", Double.POSITIVE_INFINITY))).isEmpty());
            assertTrue(PricingParser.parse(raw(Map.of("prompt", "1e400"))).isEmpty());
        }

        @Test
        @DisplayName("абсурдная величина отбрасывается, нормальная ставка рядом остаётся")
        void absurdMagnitudeIsRejected() {
            PricingParser.PriceRates rates = PricingParser.parse(raw(Map.of(
                    "prompt", "1000000",
                    "completion", "0.000015",
                    "request", "2000000"))).orElseThrow();

            assertNull(rates.inputPointsPerMtok());
            assertEquals(new BigDecimal("1500.000000"), rates.outputPointsPerMtok());
            assertNull(rates.callPoints());
        }

        @Test
        @DisplayName("слишком длинная мантисса отбрасывается до NUMERIC(20,6)")
        void excessivePrecisionIsRejected() {
            assertTrue(PricingParser.parse(
                    raw(Map.of("prompt", "1.234567890123456789012345678901"))).isEmpty());
        }
    }
}
