package ru.agimate.controlapi.controller.manage.dto.webchat;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.controller.manage.dto.session.SessionLastMessage;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Legacy row of {@code GET /manage/webchat/contacts/}, kept for old clients. New code reads
 * {@link WebchatAgentResponse}; the flat fields are repopulated here from {@code lastSession}.
 */
@Deprecated
@Schema(description = "Deprecated: use WebchatAgentResponse from /manage/webchat/agents/", deprecated = true)
public record WebchatContactResponse(
        @Schema(description = "Agent id")
        UUID agentId,

        @Schema(description = "Agent name")
        String name,

        @Schema(description = "Agent description")
        String description,

        @Schema(description = "Whether the agent is enabled — a disabled one still shows its history")
        boolean enabled,

        @Schema(description = "Unread agent messages across all conversations with this agent")
        long unreadCount,

        @Schema(description = "Preview of the last message; null when the chat has not started")
        SessionLastMessage lastMessage,

        @Schema(description = "Session the preview came from — the one to open on tap; null when there is none")
        UUID lastSessionId,

        @Schema(description = "Freshest activity across the agent's conversations; null when there are none")
        LocalDateTime lastActivityAt,

        @Schema(description = "Whether the agent is working in one of its chats right now")
        boolean isRunning
) {

    public static WebchatContactResponse from(WebchatAgentResponse agent) {
        WebchatLastSession lastSession = agent.lastSession();
        return new WebchatContactResponse(
                agent.agentId(),
                agent.name(),
                agent.description(),
                agent.enabled(),
                agent.unreadCount(),
                lastSession != null ? lastSession.lastMessage() : null,
                lastSession != null ? lastSession.sessionId() : null,
                agent.lastActivityAt(),
                agent.isRunning());
    }
}
