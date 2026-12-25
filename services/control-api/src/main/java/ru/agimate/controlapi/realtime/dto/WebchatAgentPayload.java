package ru.agimate.controlapi.realtime.dto;

import ru.agimate.controlapi.controller.manage.dto.session.SessionLastMessage;
import ru.agimate.controlapi.controller.manage.dto.webchat.WebchatAgentResponse;
import ru.agimate.controlapi.controller.manage.dto.webchat.WebchatLastSession;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Payload of {@code webchat.agent.updated}: the agent row with the current {@code lastSession} and
 * the legacy flat {@code lastMessage}/{@code lastSessionId} fields, so clients of the deprecated
 * contact endpoint keep receiving the row they expect.
 */
public record WebchatAgentPayload(
        UUID agentId,
        String name,
        String description,
        boolean enabled,
        long unreadCount,
        SessionLastMessage lastMessage,
        UUID lastSessionId,
        WebchatLastSession lastSession,
        LocalDateTime lastActivityAt,
        boolean isRunning
) {

    public static WebchatAgentPayload from(WebchatAgentResponse agent) {
        WebchatLastSession lastSession = agent.lastSession();
        return new WebchatAgentPayload(
                agent.agentId(),
                agent.name(),
                agent.description(),
                agent.enabled(),
                agent.unreadCount(),
                lastSession != null ? lastSession.lastMessage() : null,
                lastSession != null ? lastSession.sessionId() : null,
                lastSession,
                agent.lastActivityAt(),
                agent.isRunning());
    }
}
