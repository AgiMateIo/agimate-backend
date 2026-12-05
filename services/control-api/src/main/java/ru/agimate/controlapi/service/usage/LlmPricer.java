package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.database.entities.LlmModelDefaults;
import ru.agimate.controlapi.database.entities.LlmProviderModel;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.repositories.LlmModelDefaultsRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderModelRepository;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Resolves an LLM price per field: the provider's own row wins, the curated model defaults fill
 * what the provider did not report, and the configured rates catch the rest. Per field rather than
 * per row because the sources complement each other — a provider may report input and output only.
 */
@Component
@RequiredArgsConstructor
public class LlmPricer {

    private final LlmProviderModelRepository providerModelRepository;
    private final LlmModelDefaultsRepository defaultsRepository;
    private final UsageProperties properties;

    public LlmPrice llmPrice(UUID providerId, String model) {
        LlmProviderModel provider = providerId == null || model == null
                ? null
                : providerModelRepository.findByLlmProviderIdAndModel(providerId, model).orElse(null);
        LlmModelDefaults defaults = model == null
                ? null
                : defaultsRepository.findByModel(model).orElse(null);

        EffectiveRate input = pick(
                provider == null ? null : provider.getInputPointsPerMtok(),
                defaults == null ? null : defaults.getInputPointsPerMtok(),
                properties.getInputPointsPerMtok());
        EffectiveRate output = pick(
                provider == null ? null : provider.getOutputPointsPerMtok(),
                defaults == null ? null : defaults.getOutputPointsPerMtok(),
                properties.getOutputPointsPerMtok());
        EffectiveRate cacheRead = pick(
                provider == null ? null : provider.getCacheReadPointsPerMtok(),
                defaults == null ? null : defaults.getCacheReadPointsPerMtok(),
                properties.getCacheReadPointsPerMtok());
        EffectiveRate cacheWrite = pick(
                provider == null ? null : provider.getCacheWritePointsPerMtok(),
                defaults == null ? null : defaults.getCacheWritePointsPerMtok(),
                properties.getCacheWritePointsPerMtok());

        boolean fallback = usedFallback(input) || usedFallback(output)
                || usedFallback(cacheRead) || usedFallback(cacheWrite);

        BigDecimal providerCall = provider == null ? null : provider.getCallPoints();
        BigDecimal defaultCall = defaults == null ? null : defaults.getCallPoints();
        BigDecimal callPoints = providerCall != null ? providerCall
                : defaultCall != null ? defaultCall : BigDecimal.ZERO;

        return new LlmPrice(input.value(), output.value(), cacheRead.value(), cacheWrite.value(),
                callPoints, fallback ? PricingMode.ESTIMATE_FALLBACK : PricingMode.ESTIMATE);
    }

    private static EffectiveRate pick(BigDecimal providerRate, BigDecimal defaultRate, BigDecimal fallbackRate) {
        if (providerRate != null) {
            return new EffectiveRate(providerRate, false);
        }
        if (defaultRate != null) {
            return new EffectiveRate(defaultRate, false);
        }
        return new EffectiveRate(fallbackRate == null ? BigDecimal.ZERO : fallbackRate, true);
    }

    /**
     * A zero fallback adds no cost, so the estimate is exact and the row stays {@code ESTIMATE};
     * an unknown model always has non-zero input and output fallbacks and is marked as guessed.
     */
    private static boolean usedFallback(EffectiveRate rate) {
        return rate.fromFallback() && rate.value().signum() != 0;
    }

    private record EffectiveRate(BigDecimal value, boolean fromFallback) {
    }
}
