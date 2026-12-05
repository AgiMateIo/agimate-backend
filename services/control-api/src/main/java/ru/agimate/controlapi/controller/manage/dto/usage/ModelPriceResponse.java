package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.entities.LlmProviderModel;
import ru.agimate.controlapi.database.enums.LlmProviderModelStatus;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.service.usage.LlmPriceDetail;
import ru.agimate.controlapi.service.usage.PriceSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Schema(description = "Effective price of one model, each field with the source it came from")
public record ModelPriceResponse(
        @Schema(description = "Model row ID — the key a price override is addressed by")
        UUID id,

        @Schema(description = "Owner provider")
        UUID providerId,

        @Schema(description = "Provider name")
        String providerName,

        @Schema(description = "Model id at the provider (e.g. \"moonshotai/kimi-k2.5\")")
        String model,

        @Schema(description = "Human-readable name, when the provider reports one")
        String displayName,

        @Schema(description = "Availability per the last listing refresh")
        LlmProviderModelStatus status,

        @Schema(description = "Context window in tokens (when known)")
        Integer contextWindow,

        @Schema(description = "Max output tokens (when known)")
        Integer maxOutputTokens,

        @Schema(description = "Input modalities, e.g. [\"text\",\"image\"] — \"image\" means the model has vision")
        List<String> inputModalities,

        @Schema(description = "Output modalities, e.g. [\"image\"] / [\"audio\"] — basis for model-as-tool routing")
        List<String> outputModalities,

        @Schema(description = "Supported request parameters, e.g. [\"tools\",\"reasoning\"]")
        List<String> supportedParameters,

        @Schema(description = "Points per million input tokens")
        RatedPriceResponse inputPointsPerMtok,

        @Schema(description = "Points per million output tokens")
        RatedPriceResponse outputPointsPerMtok,

        @Schema(description = "Points per million cache-read tokens")
        RatedPriceResponse cacheReadPointsPerMtok,

        @Schema(description = "Points per million cache-write tokens")
        RatedPriceResponse cacheWritePointsPerMtok,

        @Schema(description = "Flat points per call — the price of an image or another per-request model")
        RatedPriceResponse callPoints,

        @Schema(description = "The row carries hand-entered prices; discovery no longer overwrites them")
        boolean manual
) {
    public static ModelPriceResponse from(LlmProviderModel entity, String providerName,
                                          LlmPriceDetail price) {
        return new ModelPriceResponse(
                entity.getId(),
                entity.getLlmProviderId(),
                providerName,
                entity.getModel(),
                entity.getDisplayName(),
                entity.getStatus(),
                entity.getContextWindow(),
                entity.getMaxOutputTokens(),
                entity.getInputModalities(),
                entity.getOutputModalities(),
                entity.getSupportedParameters(),
                RatedPriceResponse.from(price.input()),
                RatedPriceResponse.from(price.output()),
                RatedPriceResponse.from(price.cacheRead()),
                RatedPriceResponse.from(price.cacheWrite()),
                RatedPriceResponse.from(price.call()),
                entity.getPriceOrigin() == PriceOrigin.MANUAL);
    }

    @Schema(description = "A price value and where it came from")
    public record RatedPriceResponse(
            @Schema(description = "Points per million tokens; points per call for callPoints")
            BigDecimal value,

            @Schema(description = "MANUAL — set by an admin, PROVIDER — reported by the provider, "
                    + "SEED — the curated catalogue, FALLBACK — the configured default rates, "
                    + "NONE — nothing priced the field, the value is zero")
            PriceSource source
    ) {
        static RatedPriceResponse from(LlmPriceDetail.RatedPrice rate) {
            return new RatedPriceResponse(rate.value(), rate.source());
        }
    }
}
