package ru.agimate.controlapi.service.llm.discovery;

import lombok.experimental.UtilityClass;
import ru.agimate.controlapi.service.usage.Points;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

/**
 * Price extraction from a provider's {@code /models} entry. OpenRouter-style providers report a
 * {@code pricing} object in USD: token classes per single token (points per million tokens is the
 * raw value ×100 000 000), {@code request} per call (points per call is ×100).
 *
 * <p>A missing or unparseable value is «unknown», not «free»: the field stays null and the fallback
 * chain in {@code LlmPricer} decides. Only a value the provider actually reported becomes a price.
 */
@UtilityClass
public class PricingParser {

    private static final BigDecimal POINTS_PER_USD = BigDecimal.valueOf(100);
    private static final BigDecimal POINTS_PER_USD_PER_TOKEN = BigDecimal.valueOf(100_000_000L);

    public static Optional<PriceRates> parse(Map<String, Object> rawMetadata) {
        if (rawMetadata == null) {
            return Optional.empty();
        }
        Object pricing = rawMetadata.get("pricing");
        if (!(pricing instanceof Map<?, ?> prices)) {
            return Optional.empty();
        }

        BigDecimal input = points(prices, "prompt", "input");
        BigDecimal output = points(prices, "completion", "output");
        BigDecimal cacheRead = points(prices, "input_cache_read", "cache_read");
        BigDecimal cacheWrite = points(prices, "input_cache_write", "cache_write");
        // request is a flat USD price per call, not a token rate — it must not get the ×1e6.
        BigDecimal call = callPoints(prices.get("request"));

        if (input == null && output == null && cacheRead == null && cacheWrite == null && call == null) {
            return Optional.empty();
        }
        return Optional.of(new PriceRates(input, output, cacheRead, cacheWrite, call));
    }

    /** The first parseable alias wins; an unusable one falls through to the next. */
    private static BigDecimal points(Map<?, ?> prices, String... keys) {
        for (String key : keys) {
            if (!prices.containsKey(key)) {
                continue;
            }
            BigDecimal usdPerToken = decimal(prices.get(key));
            if (usdPerToken != null) {
                return Points.of(usdPerToken.multiply(POINTS_PER_USD_PER_TOKEN)).toBigDecimal();
            }
        }
        return null;
    }

    private static BigDecimal callPoints(Object raw) {
        BigDecimal usdPerCall = decimal(raw);
        return usdPerCall == null ? null : Points.of(usdPerCall.multiply(POINTS_PER_USD)).toBigDecimal();
    }

    private static BigDecimal decimal(Object raw) {
        if (raw instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (raw instanceof String text) {
            try {
                return new BigDecimal(text.strip());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /**
     * Prices in points per million tokens; {@code callPoints} is the flat price of one request.
     * A null rate is a class the provider did not price.
     */
    public record PriceRates(BigDecimal inputPointsPerMtok, BigDecimal outputPointsPerMtok,
                             BigDecimal cacheReadPointsPerMtok, BigDecimal cacheWritePointsPerMtok,
                             BigDecimal callPoints) {
    }
}
