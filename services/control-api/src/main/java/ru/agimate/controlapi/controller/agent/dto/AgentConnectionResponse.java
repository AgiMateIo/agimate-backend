package ru.agimate.controlapi.controller.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

@Schema(description = "Connector instance available to the agent")
public record AgentConnectionResponse(
        @Schema(description = "Connection public ID (connections.id)")
        UUID id,

        @Schema(description = "Connector code (type)")
        String connectorCode,

        @Schema(description = "Connector sub-code, null when the connector has no sub-codes")
        String subCode,

        @Schema(description = "Instance full code (connector_code + sub_code)")
        String fullCode,

        @Schema(description = "Connection display name")
        String name
) {
}
