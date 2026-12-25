package ru.agimate.controlapi.realtime;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.controller.manage.dto.session.SessionResponse;
import ru.agimate.controlapi.database.entities.AgentSession;
import ru.agimate.controlapi.database.repositories.AgentSessionRepository;
import ru.agimate.controlapi.realtime.RealtimeEvent.AgentDelivery;
import ru.agimate.controlapi.realtime.RealtimeEvent.AgentRequestChanged;
import ru.agimate.controlapi.realtime.RealtimeEvent.AppToolCall;
import ru.agimate.controlapi.realtime.RealtimeEvent.BoardTaskChanged;
import ru.agimate.controlapi.realtime.RealtimeEvent.SessionChanged;
import ru.agimate.controlapi.realtime.RealtimeEvent.SessionToolCallUpdated;
import ru.agimate.controlapi.realtime.RealtimeEvent.WebchatMessageRecorded;
import ru.agimate.controlapi.realtime.dto.CentrifugoMessage;
import ru.agimate.controlapi.realtime.dto.SessionToolCallPayload;
import ru.agimate.controlapi.realtime.dto.WebchatAgentPayload;
import ru.agimate.controlapi.realtime.dto.WebchatMessagePayload;
import ru.agimate.controlapi.service.channel.handler.WebchatChannelHandler;
import ru.agimate.controlapi.service.session.SessionRows;
import ru.agimate.controlapi.service.team.AgentRequestQueryService;
import ru.agimate.controlapi.service.webchat.WebchatAgentRows;
import ru.agimate.controlapi.service.webchat.WebchatAttachment;
import ru.agimate.controlapi.storage.SignedFileUrlService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The whole channel contract on one screen: which channel, type, tags and payload every
 * {@link RealtimeEvent} becomes (docs/contracts/centrifugo-channels.md). Called after the commit, so
 * a row read here is the committed one. The interface is sealed — an event without a branch does not
 * compile.
 */
@Component
@RequiredArgsConstructor
public class RealtimeMessages {

    public static final String SESSION_CREATED = "session.created";
    public static final String SESSION_UPDATED = "session.updated";
    public static final String WEBCHAT_AGENT_UPDATED = "webchat.agent.updated";
    public static final String WEBCHAT_MESSAGE = "webchat.message";
    public static final String SESSION_TOOL_CALL = "session.tool_call";
    public static final String TOOL_CALL = "toolCall";

    private final AgentSessionRepository agentSessionRepository;
    private final SessionRows sessionRows;
    private final WebchatAgentRows agentRows;
    private final AgentRequestQueryService agentRequestQueryService;
    private final SignedFileUrlService signedFileUrlService;

    /** One publication: {@code data} goes to the channel as is. */
    public record Message(String channel, Object data, Map<String, String> tags) {

        static Message of(String channel, String type, Object payload, Map<String, String> tags) {
            return new Message(channel, new CentrifugoMessage<>(type, payload), tags);
        }
    }

    public List<Message> render(RealtimeEvent event) {
        return switch (event) {
            case SessionChanged e -> session(e);
            case SessionToolCallUpdated e -> List.of(Message.of(RealtimeChannels.user(e.userId()),
                    SESSION_TOOL_CALL, new SessionToolCallPayload(e.sessionId(), e.toolCallIds(), e.toolCalls()),
                    Map.of("entity", "session.tool_call",
                            "agentId", e.agentId().toString(),
                            "sessionId", e.sessionId().toString())));
            case WebchatMessageRecorded e -> webchatMessage(e);
            case BoardTaskChanged e -> List.of(Message.of(RealtimeChannels.user(e.userId()), e.type(), e.task(),
                    Map.of("entity", "board.task", "boardId", e.boardId().toString())));
            case AgentRequestChanged e -> agentRequestQueryService.forEvent(e.threadId())
                    .map(request -> List.of(Message.of(RealtimeChannels.user(request.userId()), e.type(),
                            request.request(),
                            Map.of("entity", "agent.request", "teamId", request.teamId().toString()))))
                    .orElse(List.of());
            // The agent's own envelope, no wrapper: an external agent parses AgentMessage directly.
            case AgentDelivery e -> List.of(new Message(RealtimeChannels.agent(e.agentId()), e.message(), Map.of()));
            case AppToolCall e -> List.of(Message.of(RealtimeChannels.app(e.appId()), TOOL_CALL, e.payload(), Map.of()));
        };
    }

    /** The session row, and for a webchat conversation its agent's contact row — the unread sum across chats. */
    private List<Message> session(SessionChanged e) {
        AgentSession session = agentSessionRepository.findById(e.sessionId()).orElse(null);
        if (session == null) {
            return List.of();
        }
        String channel = RealtimeChannels.user(session.getUserId());
        String agentId = session.getAgentId().toString();
        SessionResponse row = sessionRows.of(session);
        List<Message> messages = new ArrayList<>();
        messages.add(Message.of(channel, e.created() ? SESSION_CREATED : SESSION_UPDATED, row,
                Map.of("entity", "session", "agentId", agentId)));
        if (WebchatChannelHandler.CONNECTOR_CODE.equals(session.getConnectorCode())) {
            agentRows.find(session.getAgentId()).ifPresent(agent -> messages.add(
                    Message.of(channel, WEBCHAT_AGENT_UPDATED, WebchatAgentPayload.from(agent),
                            Map.of("entity", "webchat.agent", "agentId", agentId))));
        }
        return messages;
    }

    /** Links to attachments are signed here, at sending: a stored one would have expired. */
    private List<Message> webchatMessage(WebchatMessageRecorded e) {
        WebchatMessagePayload payload = new WebchatMessagePayload(e.sessionId(), e.channelId(), e.agentId(),
                e.messageId(), e.direction(), e.stream(), e.text(),
                WebchatAttachment.fromStored(e.parts(), e.userId(), signedFileUrlService::issue),
                e.toolCallIds(), e.error(), e.createdAt());
        return List.of(Message.of(RealtimeChannels.user(e.userId()), WEBCHAT_MESSAGE, payload,
                Map.of("entity", "webchat.message",
                        "agentId", e.agentId().toString(), "sessionId", e.sessionId().toString())));
    }
}
