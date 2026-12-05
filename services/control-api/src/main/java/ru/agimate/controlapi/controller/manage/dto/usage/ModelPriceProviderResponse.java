package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

@Schema(description = "A platform LLM provider whose models have prices")
public record ModelPriceProviderResponse(
        @Schema(description = "Provider ID — the filter of the price list")
        UUID id,

        @Schema(description = "Provider name")
        String name
) {
}
