package ru.agimate.controlapi.controller.agent.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

@Schema(description = "Trigger of one connection available to the agent")
public record AgentTriggerResponse(
        @Schema(description = "Connection public ID the trigger belongs to")
        UUID connectionId,

        @Schema(description = "Connector code (type)")
        String connectorCode,

        @Schema(description = "Instance full code")
        String fullCode,

        @Schema(description = "Trigger name")
        String name,

        @Schema(description = "Qualified trigger label for display ({namespace}.{name}); triggers are not "
                + "LLM function names", example = "telegram_my_bot.message_received")
        String displayName
) {
}
