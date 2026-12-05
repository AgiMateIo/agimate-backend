package ru.agimate.controlapi.service.llm.defaults;

import java.math.BigDecimal;
import java.util.List;

/**
 * One entry of {@code seed/llm-models.yaml} as read from disk. Every field but {@code model} is
 * nullable — the snapshot carries whatever the source listing reported, and a gap means «unknown»,
 * which is exactly how the fallback treats it.
 *
 * <p>The four token price fields are USD per million tokens, the unit provider catalogues publish;
 * {@code callUsd} is USD per call. The bootstrap converts both into points (cents).
 *
 * @param model the model's id at the provider, and the key the fallback is looked up by
 */
public record LlmModelDefaultsSeedEntry(
        String model,
        String displayName,
        Integer contextWindow,
        Integer maxOutputTokens,
        List<String> inputModalities,
        List<String> outputModalities,
        List<String> supportedParameters,
        BigDecimal inputUsdPerMtok,
        BigDecimal outputUsdPerMtok,
        BigDecimal cacheReadUsdPerMtok,
        BigDecimal cacheWriteUsdPerMtok,
        BigDecimal callUsd
) {

    /** An entry without prices is valid — it just does not claim provenance for the row's prices. */
    public boolean hasPrice() {
        return inputUsdPerMtok != null
                || outputUsdPerMtok != null
                || cacheReadUsdPerMtok != null
                || cacheWriteUsdPerMtok != null
                || callUsd != null;
    }
}
