package ru.agimate.controlapi.database.projections;

import ru.agimate.controlapi.database.enums.LlmProviderModelStatus;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The columns of a registry row the resolver needs to pick and finalise a model: status, declared
 * modalities and the parameters merged into {@code extra_body}. {@code raw_metadata}, prices and
 * listing timestamps are left out — only the single picked model of a media purpose reads the raw
 * listing entry. Models collide across providers, so the key is the pair
 * ({@code llmProviderId}, {@code model}).
 */
public record LlmModelRow(
        UUID llmProviderId,
        String model,
        LlmProviderModelStatus status,
        List<String> inputModalities,
        List<String> outputModalities,
        Integer maxOutputTokens,
        Integer contextWindow,
        List<String> supportedParameters,
        Map<String, Object> extraBody) {
}
