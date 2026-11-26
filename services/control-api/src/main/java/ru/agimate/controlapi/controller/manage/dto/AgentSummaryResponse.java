package ru.agimate.controlapi.controller.manage.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.entities.Agent;

import java.util.UUID;

@Schema(description = "Lightweight agent summary")
public record AgentSummaryResponse(
        @Schema(description = "Agent ID")
        UUID id,

        @Schema(description = "Agent name")
        String name,

        @Schema(description = "Agent description")
        String description,

        @Schema(description = "Agent instructions")
        String instructions,

        @Schema(description = "Whether the agent is enabled")
        boolean enabled,

        @Schema(description = "Whether the skill advanced since this agent installed it — only meaningful "
                + "in a skill's own agent listing, false everywhere else")
        boolean needsReinstall
) {
    public static AgentSummaryResponse from(Agent agent) {
        return from(agent, false);
    }

    public static AgentSummaryResponse from(Agent agent, boolean needsReinstall) {
        return new AgentSummaryResponse(
                agent.getId(),
                agent.getName(),
                agent.getDescription(),
                agent.getInstructions(),
                agent.isEnabled(),
                needsReinstall
        );
    }
}
