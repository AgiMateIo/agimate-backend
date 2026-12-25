package ru.agimate.controlapi.service.webchat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.controlapi.controller.manage.dto.webchat.WebchatAgentResponse;
import ru.agimate.controlapi.controller.manage.dto.webchat.WebchatContactResponse;
import ru.agimate.controlapi.controller.manage.dto.webchat.WebchatLastSession;
import ru.agimate.controlapi.controller.manage.dto.webchat.WebchatSendMessageRequest;
import ru.agimate.controlapi.controller.manage.dto.webchat.WebchatSendResponse;
import ru.agimate.controlapi.controller.manage.dto.session.SessionResponse;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.Channel;
import ru.agimate.controlapi.database.entities.AgentSession;
import ru.agimate.controlapi.database.entities.StoredFile;
import ru.agimate.controlapi.database.enums.WebchatMessageDirection;
import ru.agimate.controlapi.service.channel.handler.dto.Part;
import ru.agimate.controlapi.database.repositories.AgentRepository;
import ru.agimate.controlapi.database.repositories.ChannelRepository;
import ru.agimate.controlapi.database.repositories.WebchatMessageRepository;
import ru.agimate.controlapi.service.AgentRunQueryService;
import ru.agimate.controlapi.service.channel.ChannelService;
import ru.agimate.controlapi.service.session.AgentSessionService;
import ru.agimate.controlapi.service.connection.ConnectionBindingService;
import ru.agimate.controlapi.service.trigger.Trigger;
import ru.agimate.controlapi.service.trigger.TriggerRouterService;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("WebchatService")
class WebchatServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();
    private static final UUID CHANNEL_ID = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();

    @Mock
    private AgentRepository agentRepository;
    @Mock
    private ChannelRepository channelRepository;
    @Mock
    private ChannelService channelService;
    @Mock
    private AgentSessionService agentSessionService;
    @Mock
    private AgentRunQueryService agentRunQueryService;
    @Mock
    private ConnectionBindingService connectionBindingService;
    @Mock
    private TriggerRouterService triggerRouterService;
    @Mock
    private WebchatMessagePublisher webchatMessagePublisher;
    @Mock
    private WebchatMessageRepository webchatMessageRepository;
    @Mock
    private ru.agimate.controlapi.storage.FileStorageService fileStorageService;

    private WebchatService webchatService;

    private Agent agent;
    private Channel channel;
    private AgentSession session;

    @BeforeEach
    void setUp() {
        webchatService = new WebchatService(agentRepository, channelRepository, channelService,
                agentSessionService, new WebchatAgentRows(agentRepository, webchatMessageRepository, agentRunQueryService),
                connectionBindingService, triggerRouterService,
                webchatMessagePublisher, webchatMessageRepository, fileStorageService);
        agent = Agent.builder().id(AGENT_ID).userId(USER_ID).name("Assistant").build();
        channel = Channel.builder()
                .id(CHANNEL_ID)
                .userId(USER_ID)
                .agentId(AGENT_ID)
                .connectorCode("webchat")
                .connectionId(CONNECTION_ID)
                .build();
        session = AgentSession.builder()
                .id(SESSION_ID)
                .userId(USER_ID)
                .agentId(AGENT_ID)
                .connectorCode("webchat")
                .channelId(CHANNEL_ID)
                .build();
    }

    private AgentConnection binding() {
        return AgentConnection.builder().agentId(AGENT_ID).connectionId(CONNECTION_ID).build();
    }

    @Nested
    @DisplayName("startSession — binding и канал лениво, сессия всегда новая")
    class StartSession {

        @Test
        @DisplayName("существующий канал переиспользуется")
        void reusesChannel() {
            when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.of(agent));
            when(connectionBindingService.bindInternal(USER_ID, AGENT_ID, "webchat"))
                    .thenReturn(binding());
            when(channelRepository.findByAgentIdAndConnectorCodeAndConnectionIdAndDeletedAtIsNull(
                    AGENT_ID, "webchat", CONNECTION_ID)).thenReturn(Optional.of(channel));
            when(agentSessionService.createNew(channel, null)).thenReturn(session);

            SessionResponse response = webchatService.startSession(USER_ID, AGENT_ID);

            assertEquals(SESSION_ID, response.id());
            assertEquals(AGENT_ID, response.agentId());
            verify(channelService, never()).create(any(), any());
        }

        @Test
        @DisplayName("без канала — создаётся через ChannelService с handler'ом webchat")
        void createsChannel() {
            when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.of(agent));
            when(connectionBindingService.bindInternal(USER_ID, AGENT_ID, "webchat"))
                    .thenReturn(binding());
            when(channelRepository.findByAgentIdAndConnectorCodeAndConnectionIdAndDeletedAtIsNull(
                    AGENT_ID, "webchat", CONNECTION_ID)).thenReturn(Optional.empty());
            when(channelService.create(eq(USER_ID), any())).thenReturn(channel);
            when(agentSessionService.createNew(channel, null)).thenReturn(session);

            webchatService.startSession(USER_ID, AGENT_ID);

            ArgumentCaptor<ChannelService.CreateChannelData> data =
                    ArgumentCaptor.forClass(ChannelService.CreateChannelData.class);
            verify(channelService).create(eq(USER_ID), data.capture());
            assertEquals(AGENT_ID, data.getValue().agentId());
            assertEquals("webchat", data.getValue().channelHandler());
            assertEquals("webchat", data.getValue().connectorCode());
            assertEquals(CONNECTION_ID.toString(), data.getValue().connectionId());
        }
    }

    @Nested
    @DisplayName("send — UI-строка + echo + триггер с audience и declared session")
    class Send {

        private void stubOwnedSession() {
            when(agentSessionService.getById(SESSION_ID)).thenReturn(session);
            when(channelRepository.findById(CHANNEL_ID)).thenReturn(Optional.of(channel));
        }

        @Test
        @DisplayName("триггер несёт webchat/connectionId, targetAgentIds=[agent] и prompt(channel, session)")
        void routesDirectedTrigger() {
            stubOwnedSession();

            WebchatSendResponse response = webchatService.send(USER_ID, SESSION_ID,
                    new WebchatSendMessageRequest("привет", null));

            verify(webchatMessagePublisher).record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                    WebchatMessageDirection.USER, null, response.messageId(), "привет", List.of());
            verify(agentSessionService).setTitleIfEmpty(session, "привет");

            ArgumentCaptor<Trigger> captor = ArgumentCaptor.forClass(Trigger.class);
            verify(triggerRouterService).routeTrigger(eq(USER_ID), captor.capture());
            Trigger trigger = captor.getValue();
            assertEquals("webchat", trigger.connectorCode());
            assertEquals(CONNECTION_ID.toString(), trigger.connectionId());
            assertEquals("message_received", trigger.name());
            assertEquals("привет", trigger.data().get("text"));
            assertEquals(SESSION_ID.toString(), trigger.data().get("sessionId"));
            assertEquals(response.messageId(), trigger.data().get("messageId"));
            assertEquals(List.of(AGENT_ID), trigger.context().audience().targetAgentIds());
            assertEquals(CHANNEL_ID, trigger.context().channels().prompt().channelId());
            assertEquals(SESSION_ID, trigger.context().channels().prompt().sessionId());
        }

        @Test
        @DisplayName("закрытая сессия — 400, ничего не отправляется")
        void closedSessionRejected() {
            session.setClosedAt(LocalDateTime.now());
            stubOwnedSession();

            assertThrows(BadRequestStatusException.class, () -> webchatService.send(USER_ID, SESSION_ID,
                    new WebchatSendMessageRequest("привет", null)));
            verifyNoInteractions(triggerRouterService, webchatMessagePublisher);
        }

        @Test
        @DisplayName("part без fileId — 400, ничего не отправляется")
        void partMissingFileId() {
            stubOwnedSession();

            assertThrows(BadRequestStatusException.class, () -> webchatService.send(USER_ID, SESSION_ID,
                    new WebchatSendMessageRequest("привет", List.of(Map.of("type", "image")))));
            verifyNoInteractions(triggerRouterService, webchatMessagePublisher);
        }

        @Test
        @DisplayName("part с чужим/протухшим fileId — 400")
        void partNotReadable() {
            stubOwnedSession();
            when(fileStorageService.findReadable(USER_ID, "agf_x")).thenReturn(Optional.empty());

            assertThrows(BadRequestStatusException.class, () -> webchatService.send(USER_ID, SESSION_ID,
                    new WebchatSendMessageRequest("привет", List.of(Map.of("fileId", "agf_x")))));
            verifyNoInteractions(triggerRouterService, webchatMessagePublisher);
        }

        @Test
        @DisplayName("ни текста, ни вложений — 400")
        void emptyMessageRejected() {
            stubOwnedSession();

            assertThrows(BadRequestStatusException.class, () -> webchatService.send(USER_ID, SESSION_ID,
                    new WebchatSendMessageRequest("  ", null)));
            verifyNoInteractions(triggerRouterService, webchatMessagePublisher);
        }

        @Test
        @DisplayName("валидный fileId → part в data триггера и в echo, type выведен из mime")
        void sendsWithParts() {
            stubOwnedSession();
            StoredFile file = StoredFile.builder()
                    .id(UUID.randomUUID()).userId(USER_ID).mime("image/png").sizeBytes(4096L).build();
            when(fileStorageService.findReadable(USER_ID, "agf_x")).thenReturn(Optional.of(file));

            WebchatSendResponse response = webchatService.send(USER_ID, SESSION_ID,
                    new WebchatSendMessageRequest(null, List.of(Map.of("fileId", "agf_x"))));

            ArgumentCaptor<List<Part>> partsCaptor = ArgumentCaptor.forClass(List.class);
            verify(webchatMessagePublisher).record(eq(USER_ID), eq(AGENT_ID), eq(CHANNEL_ID), eq(SESSION_ID),
                    eq(WebchatMessageDirection.USER), isNull(), eq(response.messageId()), isNull(),
                    partsCaptor.capture());
            List<Part> echoed = partsCaptor.getValue();
            assertEquals(1, echoed.size());
            assertEquals("image", echoed.get(0).type());
            assertEquals("image/png", echoed.get(0).mime());
            assertEquals("agf_x", echoed.get(0).storageRef());
            assertEquals(4096L, echoed.get(0).size());

            ArgumentCaptor<Trigger> captor = ArgumentCaptor.forClass(Trigger.class);
            verify(triggerRouterService).routeTrigger(eq(USER_ID), captor.capture());
            List<?> dataParts = (List<?>) captor.getValue().data().get("parts");
            assertEquals(1, dataParts.size());
            Map<?, ?> part = (Map<?, ?>) dataParts.get(0);
            assertEquals("image", part.get("type"));
            assertEquals("agf_x", part.get("fileId"));
        }

        @Test
        @DisplayName("отправка отмечает прочитанным всё, что было в сессии до неё")
        void sendMarksConversationRead() {
            stubOwnedSession();

            webchatService.send(USER_ID, SESSION_ID, new WebchatSendMessageRequest("привет", null));

            verify(agentSessionService).markReadThroughLatest(SESSION_ID);
        }

        @Test
        @DisplayName("чужая сессия — Forbidden")
        void foreignSessionForbidden() {
            channel.setUserId(UUID.randomUUID());
            stubOwnedSession();

            assertThrows(ForbiddenStatusException.class, () -> webchatService.send(USER_ID, SESSION_ID,
                    new WebchatSendMessageRequest("привет", null)));
            verifyNoInteractions(triggerRouterService, webchatMessagePublisher);
        }

        @Test
        @DisplayName("не-webchat канал — 400")
        void nonWebchatSessionRejected() {
            channel.setConnectorCode("telegram");
            stubOwnedSession();

            assertThrows(BadRequestStatusException.class, () -> webchatService.send(USER_ID, SESSION_ID,
                    new WebchatSendMessageRequest("привет", null)));
        }
    }

    @Nested
    @DisplayName("listAgents — агент как строка веб-чата")
    class ListAgents {

        private Page<Object[]> contactRow(Object chatActivityAt) {
            return new PageImpl<>(List.<Object[]>of(
                    new Object[]{AGENT_ID, "Assistant", "Личный ассистент", true, chatActivityAt}));
        }

        @Test
        @DisplayName("строка склеивает агента с последней сессией: id, заголовок и превью из одной строки")
        void mapsChatState() {
            UUID lastSessionId = UUID.randomUUID();
            LocalDateTime at = LocalDateTime.of(2026, 8, 15, 12, 0);
            when(agentRepository.findChatContacts(eq(USER_ID), eq("webchat"), any(Pageable.class)))
                    .thenReturn(contactRow(Timestamp.valueOf(at)));
            when(webchatMessageRepository.countUnreadByAgentIds(List.of(AGENT_ID)))
                    .thenReturn(List.<Object[]>of(new Object[]{AGENT_ID, 2L}));
            when(webchatMessageRepository.findLastMessagesByAgentIds(List.of(AGENT_ID)))
                    .thenReturn(List.<Object[]>of(new Object[]{
                            AGENT_ID, lastSessionId, "Погода на завтра", "AGENT", "готово", false,
                            Timestamp.valueOf(at)}));
            when(agentRunQueryService.liveAgentIds(List.of(AGENT_ID), "webchat"))
                    .thenReturn(Set.of(AGENT_ID));

            WebchatAgentResponse agent =
                    webchatService.listAgents(USER_ID, 0, 50).getContent().get(0);

            assertEquals(AGENT_ID, agent.agentId());
            assertEquals("Assistant", agent.name());
            assertEquals(2L, agent.unreadCount());
            assertEquals(at, agent.lastActivityAt());
            assertTrue(agent.isRunning());
            WebchatLastSession lastSession = agent.lastSession();
            assertNotNull(lastSession);
            assertEquals(lastSessionId, lastSession.sessionId());
            assertEquals("Погода на завтра", lastSession.title());
            assertEquals("готово", lastSession.lastMessage().text());
            assertEquals("AGENT", lastSession.lastMessage().direction());
            assertFalse(lastSession.lastMessage().hasAttachments());
            assertEquals(at, lastSession.lastMessage().createdAt());
        }

        @Test
        @DisplayName("агент, которому ещё не писали — пустая строка, а не пропуск")
        void agentWithoutChat() {
            when(agentRepository.findChatContacts(eq(USER_ID), eq("webchat"), any(Pageable.class)))
                    .thenReturn(contactRow(null));

            WebchatAgentResponse agent =
                    webchatService.listAgents(USER_ID, 0, 50).getContent().get(0);

            assertEquals(0L, agent.unreadCount());
            assertNull(agent.lastSession());
            assertNull(agent.lastActivityAt());
            assertFalse(agent.isRunning());
        }

        @Test
        @DisplayName("новая пустая сессия — lastActivityAt есть, lastSession null")
        void freshEmptySession() {
            LocalDateTime at = LocalDateTime.of(2026, 8, 15, 12, 0);
            when(agentRepository.findChatContacts(eq(USER_ID), eq("webchat"), any(Pageable.class)))
                    .thenReturn(contactRow(Timestamp.valueOf(at)));

            WebchatAgentResponse agent =
                    webchatService.listAgents(USER_ID, 0, 50).getContent().get(0);

            assertEquals(at, agent.lastActivityAt());
            assertNull(agent.lastSession());
        }

        @Test
        @DisplayName("заголовок null (первое сообщение без текста) — lastSession есть, title null")
        void titleMayBeNull() {
            UUID lastSessionId = UUID.randomUUID();
            when(agentRepository.findChatContacts(eq(USER_ID), eq("webchat"), any(Pageable.class)))
                    .thenReturn(contactRow(Timestamp.valueOf(LocalDateTime.of(2026, 8, 15, 12, 0))));
            when(webchatMessageRepository.findLastMessagesByAgentIds(List.of(AGENT_ID)))
                    .thenReturn(List.<Object[]>of(new Object[]{
                            AGENT_ID, lastSessionId, null, "USER", null, true,
                            Timestamp.valueOf(LocalDateTime.of(2026, 8, 15, 12, 0))}));

            WebchatAgentResponse agent =
                    webchatService.listAgents(USER_ID, 0, 50).getContent().get(0);

            assertNotNull(agent.lastSession());
            assertEquals(lastSessionId, agent.lastSession().sessionId());
            assertNull(agent.lastSession().title());
            assertNull(agent.lastSession().lastMessage().text());
            assertTrue(agent.lastSession().lastMessage().hasAttachments());
        }

        @Test
        @DisplayName("find — живое событие получает lastSession из того же маппера")
        void findUsesSameLastSessionMapping() {
            UUID lastSessionId = UUID.randomUUID();
            LocalDateTime at = LocalDateTime.of(2026, 8, 15, 12, 0);
            when(agentRepository.findChatContact(AGENT_ID, "webchat"))
                    .thenReturn(List.<Object[]>of(new Object[]{
                            AGENT_ID, "Assistant", "Личный ассистент", true, Timestamp.valueOf(at)}));
            when(webchatMessageRepository.findLastMessagesByAgentIds(List.of(AGENT_ID)))
                    .thenReturn(List.<Object[]>of(new Object[]{
                            AGENT_ID, lastSessionId, "Погода на завтра", "AGENT", "готово", false,
                            Timestamp.valueOf(at)}));
            WebchatAgentRows rows = new WebchatAgentRows(agentRepository, webchatMessageRepository, agentRunQueryService);

            WebchatAgentResponse agent = rows.find(AGENT_ID).orElseThrow();

            assertEquals(lastSessionId, agent.lastSession().sessionId());
            assertEquals("Погода на завтра", agent.lastSession().title());
        }
    }

    @Nested
    @DisplayName("listContacts — deprecated-прокси со старыми полями")
    class ListContacts {

        private Page<Object[]> contactRow(Object chatActivityAt) {
            return new PageImpl<>(List.<Object[]>of(
                    new Object[]{AGENT_ID, "Assistant", "Личный ассистент", true, chatActivityAt}));
        }

        @Test
        @DisplayName("перезаполняет lastMessage и lastSessionId из lastSession")
        @SuppressWarnings("deprecation")
        void repopulatesLegacyFields() {
            UUID lastSessionId = UUID.randomUUID();
            LocalDateTime at = LocalDateTime.of(2026, 8, 15, 12, 0);
            when(agentRepository.findChatContacts(eq(USER_ID), eq("webchat"), any(Pageable.class)))
                    .thenReturn(contactRow(Timestamp.valueOf(at)));
            when(webchatMessageRepository.findLastMessagesByAgentIds(List.of(AGENT_ID)))
                    .thenReturn(List.<Object[]>of(new Object[]{
                            AGENT_ID, lastSessionId, "Погода на завтра", "AGENT", "готово", false,
                            Timestamp.valueOf(at)}));

            WebchatContactResponse contact =
                    webchatService.listContacts(USER_ID, 0, 50).getContent().get(0);

            assertEquals(lastSessionId, contact.lastSessionId());
            assertEquals("готово", contact.lastMessage().text());
            assertEquals(at, contact.lastActivityAt());
        }

        @Test
        @DisplayName("без сообщений — старые поля null")
        @SuppressWarnings("deprecation")
        void legacyFieldsNullWithoutChat() {
            when(agentRepository.findChatContacts(eq(USER_ID), eq("webchat"), any(Pageable.class)))
                    .thenReturn(contactRow(null));

            WebchatContactResponse contact =
                    webchatService.listContacts(USER_ID, 0, 50).getContent().get(0);

            assertNull(contact.lastMessage());
            assertNull(contact.lastSessionId());
            assertNull(contact.lastActivityAt());
        }
    }
}
