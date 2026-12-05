package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "A connector with the tools it registers for the price list")
public record ToolCatalogueResponse(
        @Schema(description = "Connector code — the first half of a price key")
        String connectorCode,

        @Schema(description = "Human-readable connector name")
        String connectorName,

        @Schema(description = "What the connector does")
        String connectorDescription,

        @Schema(description = "The connector's tools, sorted by name")
        List<ToolCatalogueToolResponse> tools
) {
}
