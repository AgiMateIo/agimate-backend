package ru.agimate.controlapi.controller.manage.dto.llm;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.entities.LlmModelDefaults;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Schema(description = "One row of the curated model fallback (`llm_model_defaults`)")
public record ModelDefaultResponse(
        @Schema(description = "Row ID — the key the update and reset endpoints address")
        UUID id,

        @Schema(description = "Model id at the provider (e.g. \"moonshotai/kimi-k2.5\")")
        String model,

        @Schema(description = "Human-readable name")
        String displayName,

        @Schema(description = "Context window in tokens")
        Integer contextWindow,

        @Schema(description = "Ceiling on response tokens")
        Integer maxOutputTokens,

        @Schema(description = "Input modalities: text, image, audio, video, file")
        List<String> inputModalities,

        @Schema(description = "Output modalities")
        List<String> outputModalities,

        @Schema(description = "Request parameters the model accepts — the registry picks "
                + "max_tokens or max_completion_tokens from this list")
        List<String> supportedParameters,

        @Schema(description = "Points per million input tokens (1 point = 1 cent)")
        BigDecimal inputPointsPerMtok,

        @Schema(description = "Points per million output tokens")
        BigDecimal outputPointsPerMtok,

        @Schema(description = "Points per million cache-read tokens")
        BigDecimal cacheReadPointsPerMtok,

        @Schema(description = "Points per million cache-write tokens")
        BigDecimal cacheWritePointsPerMtok,

        @Schema(description = "Flat points per call")
        BigDecimal callPoints,

        @Schema(description = "The row is maintained by hand: the shipped snapshot skips it")
        boolean manual,

        @Schema(description = "The model id is present in the shipped snapshot, so it can be reset to it")
        boolean seeded
) {
    public static ModelDefaultResponse from(LlmModelDefaults row, boolean seeded) {
        return new ModelDefaultResponse(
                row.getId(),
                row.getModel(),
                row.getDisplayName(),
                row.getContextWindow(),
                row.getMaxOutputTokens(),
                row.getInputModalities(),
                row.getOutputModalities(),
                row.getSupportedParameters(),
                row.getInputPointsPerMtok(),
                row.getOutputPointsPerMtok(),
                row.getCacheReadPointsPerMtok(),
                row.getCacheWritePointsPerMtok(),
                row.getCallPoints(),
                row.isManual(),
                seeded);
    }
}
