package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.database.entities.LlmModelDefaults;
import ru.agimate.controlapi.database.entities.LlmProviderModel;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.repositories.LlmModelDefaultsRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderModelRepository;
import ru.agimate.controlapi.service.usage.LlmPriceDetail.RatedPrice;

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
        return detail(providerId, model).toPrice();
    }

    /** The same merge as {@link #llmPrice}, keeping each field's origin for the admin price sheet. */
    public LlmPriceDetail detail(UUID providerId, String model) {
        LlmProviderModel provider = providerId == null || model == null
                ? null
                : providerModelRepository.findByLlmProviderIdAndModel(providerId, model).orElse(null);
        LlmModelDefaults defaults = model == null
                ? null
                : defaultsRepository.findByModel(model).orElse(null);

        RatedPrice input = pick(
                provider == null ? null : provider.getInputPointsPerMtok(), originOf(provider),
                defaults == null ? null : defaults.getInputPointsPerMtok(), originOf(defaults),
                properties.getInputPointsPerMtok());
        RatedPrice output = pick(
                provider == null ? null : provider.getOutputPointsPerMtok(), originOf(provider),
                defaults == null ? null : defaults.getOutputPointsPerMtok(), originOf(defaults),
                properties.getOutputPointsPerMtok());
        RatedPrice cacheRead = pick(
                provider == null ? null : provider.getCacheReadPointsPerMtok(), originOf(provider),
                defaults == null ? null : defaults.getCacheReadPointsPerMtok(), originOf(defaults),
                properties.getCacheReadPointsPerMtok());
        RatedPrice cacheWrite = pick(
                provider == null ? null : provider.getCacheWritePointsPerMtok(), originOf(provider),
                defaults == null ? null : defaults.getCacheWritePointsPerMtok(), originOf(defaults),
                properties.getCacheWritePointsPerMtok());
        RatedPrice call = pick(
                provider == null ? null : provider.getCallPoints(), originOf(provider),
                defaults == null ? null : defaults.getCallPoints(), originOf(defaults), null);

        boolean fallback = usedFallback(input) || usedFallback(output)
                || usedFallback(cacheRead) || usedFallback(cacheWrite);

        return new LlmPriceDetail(input, output, cacheRead, cacheWrite, call,
                fallback ? PricingMode.ESTIMATE_FALLBACK : PricingMode.ESTIMATE);
    }

    private static PriceSource originOf(LlmProviderModel provider) {
        // A null origin on a stored price means the discovery wrote it before the column existed.
        return provider != null && provider.getPriceOrigin() == PriceOrigin.MANUAL
                ? PriceSource.MANUAL : PriceSource.PROVIDER;
    }

    private static PriceSource originOf(LlmModelDefaults defaults) {
        return defaults != null && defaults.getPriceOrigin() == PriceOrigin.MANUAL
                ? PriceSource.MANUAL : PriceSource.SEED;
    }

    /**
     * A field with neither a stored rate nor a configured fallback is priced at zero — not a billing
     * failure. {@code NONE} keeps that distinguishable from an explicitly seeded zero.
     */
    private static RatedPrice pick(BigDecimal providerRate, PriceSource providerSource,
                                   BigDecimal defaultRate, PriceSource defaultSource,
                                   BigDecimal fallbackRate) {
        if (providerRate != null) {
            return new RatedPrice(providerRate, providerSource);
        }
        if (defaultRate != null) {
            return new RatedPrice(defaultRate, defaultSource);
        }
        if (fallbackRate != null) {
            return new RatedPrice(fallbackRate, PriceSource.FALLBACK);
        }
        return new RatedPrice(BigDecimal.ZERO, PriceSource.NONE);
    }

    /**
     * A zero fallback adds no cost, so the estimate is exact and the row stays {@code ESTIMATE};
     * an unknown model always has non-zero input and output fallbacks and is marked as guessed.
     */
    private static boolean usedFallback(RatedPrice rate) {
        return rate.source() == PriceSource.FALLBACK && rate.value().signum() != 0;
    }
}
