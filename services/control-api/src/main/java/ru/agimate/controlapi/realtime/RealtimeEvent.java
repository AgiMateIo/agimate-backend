package ru.agimate.controlapi.realtime;

import ru.agimate.controlapi.controller.manage.dto.session.ToolCallDescriptor;
import ru.agimate.controlapi.realtime.dto.ToolCallPayload;
import ru.agimate.controlapi.service.dto.AgentMessage;
import ru.agimate.controlapi.service.dto.MessageError;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What happened, as the domain tells {@link RealtimePublisher}. Plain facts: which channel, type,
 * tags and payload each one becomes is {@link RealtimeMessages}' business, and it is decided only
 * after the commit. Equal records within one transaction are sent once.
 */
public sealed interface RealtimeEvent {

    /** A listing row of the session moved; {@code created} — the session itself is new. */
    record SessionChanged(UUID sessionId, boolean created) implements RealtimeEvent {

        public static SessionChanged created(UUID sessionId) {
            return new SessionChanged(sessionId, true);
        }

        public static SessionChanged updated(UUID sessionId) {
            return new SessionChanged(sessionId, false);
        }
    }

    /**
     * A message landed in the webchat UI log.
     *
     * @param parts       the stored attachments; the links to them are signed when the event is sent
     * @param toolCallIds ids of the tool calls a {@code TOOL_CALL} line names; null on other lines
     * @param error       machine-readable descriptor of an ERROR line; null otherwise
     */
    record WebchatMessageRecorded(UUID userId, UUID agentId, UUID channelId, UUID sessionId,
                                  String messageId, String direction, String stream, String text,
                                  List<Map<String, Object>> parts, List<String> toolCallIds,
                                  MessageError error, String createdAt) implements RealtimeEvent {
    }

    /**
     * The results of tool calls landed: an inline view mounted for those calls re-reads them. The
     * descriptors name the view of every call the journal knows; {@code null} — the descriptors were
     * not resolved, and the client falls back to the per-call endpoint.
     */
    record SessionToolCallUpdated(UUID userId, UUID agentId, UUID sessionId, List<String> toolCallIds,
                                  List<ToolCallDescriptor> toolCalls) implements RealtimeEvent {
    }

    /** A board task changed; {@code type} is one of {@code BoardEventType}. */
    record BoardTaskChanged(UUID userId, UUID boardId, String type, Object task) implements RealtimeEvent {
    }

    /** A request between the agents of a team changed. */
    record AgentRequestChanged(UUID threadId, String type) implements RealtimeEvent {

        public static final String STARTED = "agent.request.started";
        public static final String APPENDED = "agent.request.appended";
        public static final String REPORTED = "agent.request.reported";
        public static final String CANCELLED = "agent.request.cancelled";
    }

    /** A trigger or a tool result for an external agent. */
    record AgentDelivery(UUID agentId, AgentMessage<?> message) implements RealtimeEvent {
    }

    /** A tool call for a connected application. */
    record AppToolCall(UUID appId, ToolCallPayload payload) implements RealtimeEvent {
    }
}
