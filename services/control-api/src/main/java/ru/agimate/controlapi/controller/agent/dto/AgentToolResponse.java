package ru.agimate.controlapi.controller.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;

import java.util.List;
import java.util.UUID;

@Schema(description = "Tool of one connection available to the agent")
public record AgentToolResponse(
        @Schema(description = "Connection public ID the tool belongs to; pass it to POST /agent/tool/call")
        UUID connectionId,

        @Schema(description = "Connector code (type)")
        String connectorCode,

        @Schema(description = "Instance full code")
        String fullCode,

        @Schema(description = "Bare tool name for POST /agent/tool/call")
        String name,

        @Schema(description = "LLM-facing tool name, the same string the worker run context and the MCP "
                + "catalog expose: {namespace}__{name} over [A-Za-z0-9_-], at most 64 chars; a collision "
                + "gets a numeric suffix", example = "time__schedule")
        String llmName,

        @Schema(description = "Tool description")
        String description,

        @Schema(description = "Top-level parameter names of inputSchema")
        List<String> params,

        @Schema(description = "Full JSON Schema of the tool input")
        JsonSchema inputSchema
) {
}
