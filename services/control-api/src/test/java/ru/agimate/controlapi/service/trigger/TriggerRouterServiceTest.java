package ru.agimate.controlapi.service.trigger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentRun;
import ru.agimate.controlapi.database.entities.TriggerLog;
import ru.agimate.controlapi.database.enums.AgentType;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.AgentRepository;
import ru.agimate.controlapi.database.repositories.AgentRunRepository;
import ru.agimate.controlapi.service.AgentDeliveryService;
import ru.agimate.controlapi.service.activity.UserActivityService;
import ru.agimate.controlapi.database.enums.FileReferenceKind;
import ru.agimate.controlapi.service.channel.handler.dto.InboundMessage;
import ru.agimate.controlapi.service.channel.handler.dto.Part;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("TriggerRouterService — кто получает триггер")
class TriggerRouterServiceTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID CONNECTION = UUID.randomUUID();

    @Mock
    private TriggerLogService triggerLogService;
    @Mock
    private TriggerLogProbeService triggerLogProbeService;
    @Mock
    private ConnectionAccessEvaluator accessEvaluator;
    @Mock
    private AgentRepository agentRepository;
    @Mock
    private AgentDeliveryService agentDeliveryService;
    @Mock
    private ChannelRouteResolver channelRouteResolver;
    @Mock
    private AgentRunRepository agentRunRepository;
    @Mock
    private RunCancellationService runCancellationService;
    @Mock
    private ru.agimate.controlapi.service.channel.ChannelMessageOutboundService outboundService;
    @Mock
    private ru.agimate.controlapi.service.seed.ChannelTexts channelTexts;
    @Mock
    private ru.agimate.controlapi.service.session.AgentSessionService agentSessionService;
    @Mock
    private ru.agimate.controlapi.service.file.FileReferenceService fileReferenceService;
    @Mock
    private ru.agimate.controlapi.service.delivery.RunEvents runEvents;
    @Mock
    private UserActivityService userActivityService;

    @InjectMocks
    private TriggerRouterService routerService;

    private final Trigger trigger = Trigger.fromSource(
            "telegram", CONNECTION.toString(), "message", "t1", Map.of(), Instant.now());

    @BeforeEach
    void setUp() {
        TriggerLog triggerLog = TriggerLog.builder()
                .userId(USER)
                .connectorCode("telegram")
                .connectionId(CONNECTION.toString())
                .name("message")
                .build();
        triggerLog.setId(UUID.randomUUID());
        when(triggerLogService.createTriggerLog(eq(USER), any())).thenReturn(triggerLog);
        when(triggerLogProbeService.isBlockProbe(any())).thenReturn(false);
        when(accessEvaluator.evaluate(any(UUID.class), any(UUID.class), eq(PolicyKind.TRIGGER), any()))
                .thenReturn(AccessDecision.allow(null));
        when(channelRouteResolver.resolve(any(), any()))
                .thenAnswer(invocation -> ChannelResolution.direct());
        when(agentRunRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(channelTexts.get(any(), any())).thenAnswer(invocation -> invocation.getArgument(1));
    }

    /** Маршрут «это стоп-команда», как его вернул бы резолвер. */
    private void stubCancelRoute(UUID sessionId) {
        UUID channelId = UUID.randomUUID();
        when(channelRouteResolver.resolve(any(), any())).thenAnswer(invocation ->
                ChannelResolution.cancel(Channels.ofPrompt(new ChannelInfo(channelId, sessionId, null))));
    }

    private Agent boundGenericAgent() {
        Agent agent = agent(AgentType.GENERIC);
        when(agentRepository.findBoundToConnection(USER, CONNECTION)).thenReturn(List.of(agent));
        when(agentDeliveryService.supportsPush(agent)).thenReturn(true);
        return agent;
    }

    private Agent agent(AgentType type) {
        return Agent.builder().id(UUID.randomUUID()).userId(USER).name(type.name()).type(type).build();
    }

    @Nested
    @DisplayName("стоп-команда")
    class StopCommand {

        @Test
        @DisplayName("рана не создаётся вовсе — команда адресована платформе, не агенту")
        void cancelCreatesNoRun() {
            UUID sessionId = UUID.randomUUID();
            boundGenericAgent();
            stubCancelRoute(sessionId);
            when(runCancellationService.cancelSessionFromChannel(sessionId)).thenReturn(1);

            routerService.routeTrigger(USER, trigger);

            verify(agentRunRepository, never()).save(any());
            verify(agentDeliveryService, never()).deliverTrigger(any(), any(), any(), any());
        }

        @Test
        @DisplayName("что-то остановили → в чат ничего не пишем, ответом будет «Остановлено…» самого рана")
        void silentWhenSomethingWasStopped() {
            UUID sessionId = UUID.randomUUID();
            boundGenericAgent();
            stubCancelRoute(sessionId);
            when(runCancellationService.cancelSessionFromChannel(sessionId)).thenReturn(2);

            routerService.routeTrigger(USER, trigger);

            verifyNoInteractions(outboundService);
        }

        @Test
        @DisplayName("останавливать было нечего → служебный ответ в канал")
        void repliesWhenNothingWasStopped() {
            UUID sessionId = UUID.randomUUID();
            boundGenericAgent();
            stubCancelRoute(sessionId);
            when(runCancellationService.cancelSessionFromChannel(sessionId)).thenReturn(0);

            routerService.routeTrigger(USER, trigger);

            verify(outboundService).send(any(), argThat(t -> sessionId.equals(t.sessionId())), any(), any(), eq("answer"), isNull(), isNull());
        }

        @Test
        @DisplayName("живой сессии нет → отменять нечего, сразу служебный ответ")
        void repliesWithoutSession() {
            boundGenericAgent();
            stubCancelRoute(null);

            routerService.routeTrigger(USER, trigger);

            verify(runCancellationService, never()).cancelSessionFromChannel(any());
            verify(outboundService).send(any(), argThat(t -> t.sessionId() == null), any(), any(), eq("answer"), isNull(), isNull());
        }
    }

    @Nested
    @DisplayName("сессия рана")
    class RunSession {

        @Test
        @DisplayName("канала нет → сессия коннекшена, её и получает ран")
        void connectionSessionForChannellessRoute() {
            UUID connectionSession = UUID.randomUUID();
            Agent agent = boundGenericAgent();
            when(agentSessionService.forConnection(agent.getId(), USER, "telegram", CONNECTION))
                    .thenReturn(connectionSession);

            routerService.routeTrigger(USER, trigger);

            ArgumentCaptor<AgentRun> saved = ArgumentCaptor.forClass(AgentRun.class);
            verify(agentRunRepository).save(saved.capture());
            assertEquals(connectionSession, saved.getValue().getSessionId());
        }

        @Test
        @DisplayName("канал есть → его сессия, резолвер коннекшена не зовётся")
        void channelSessionWins() {
            UUID channelSession = UUID.randomUUID();
            boundGenericAgent();
            when(channelRouteResolver.resolve(any(), any())).thenAnswer(invocation ->
                    ChannelResolution.channel(
                            Channels.ofPrompt(new ChannelInfo(UUID.randomUUID(), channelSession, null)),
                            new InboundMessage("привет", List.of())));

            routerService.routeTrigger(USER, trigger);

            ArgumentCaptor<AgentRun> saved = ArgumentCaptor.forClass(AgentRun.class);
            verify(agentRunRepository).save(saved.capture());
            assertEquals(channelSession, saved.getValue().getSessionId());
            verifyNoInteractions(agentSessionService);
        }
    }

    @Nested
    @DisplayName("вложения входящего")
    class InboundFiles {

        private void stubChannelRouteWith(UUID sessionId, InboundMessage message) {
            when(channelRouteResolver.resolve(any(), any())).thenAnswer(invocation ->
                    ChannelResolution.channel(
                            Channels.ofPrompt(new ChannelInfo(UUID.randomUUID(), sessionId, null)),
                            message));
        }

        @Test
        @DisplayName("вложение попадает в разговор получателя — здесь единственное место, где сессия известна")
        void recordsInboundParts() {
            UUID sessionId = UUID.randomUUID();
            String fileId = "agf_" + UUID.randomUUID();
            Agent agent = boundGenericAgent();
            stubChannelRouteWith(sessionId, new InboundMessage("вот файл",
                    List.of(new Part("image", fileId, 1, "image/png", 7, Map.of()))));

            routerService.routeTrigger(USER, trigger);

            verify(fileReferenceService).record(eq(List.of(fileId)), eq(sessionId), eq(agent.getId()),
                    eq(FileReferenceKind.INBOUND));
        }

        @Test
        @DisplayName("не доехало до агента — не записываем: файл побывал в разговоре, только если сообщение дошло")
        void skipsWhenDeliveryFailed() {
            UUID sessionId = UUID.randomUUID();
            boundGenericAgent();
            stubChannelRouteWith(sessionId, new InboundMessage("вот файл",
                    List.of(new Part("image", "agf_" + UUID.randomUUID(), 1, "image/png", 7, Map.of()))));
            doThrow(new IllegalStateException("worker is down"))
                    .when(agentDeliveryService).deliverTrigger(any(), any(), any(), any());

            routerService.routeTrigger(USER, trigger);

            verifyNoInteractions(fileReferenceService);
        }

        @Test
        @DisplayName("сообщение без вложений в таблицу не ходит")
        void plainTextRecordsNothing() {
            boundGenericAgent();
            stubChannelRouteWith(UUID.randomUUID(), new InboundMessage("привет", List.of()));

            routerService.routeTrigger(USER, trigger);

            verifyNoInteractions(fileReferenceService);
        }
    }

    @Test
    @DisplayName("замороженный пользователь — триггер логируется, но не маршрутизируется")
    void suspendedUserIsNotRouted() {
        when(userActivityService.isSuspended(USER)).thenReturn(true);

        routerService.routeTrigger(USER, trigger);

        verify(triggerLogService).createTriggerLog(eq(USER), any());
        // The gate sits above the block-probe check, so a suspended user is not even probed.
        verifyNoInteractions(triggerLogProbeService);
        verifyNoInteractions(agentRepository, agentDeliveryService);
    }

    @Test
    @DisplayName("MCP-агент привязан к коннекшену, но триггер ему не создаёт ран")
    void mcpAgentIsNotARecipient() {
        Agent mcp = agent(AgentType.MCP);
        when(agentRepository.findBoundToConnection(USER, CONNECTION)).thenReturn(List.of(mcp));
        when(agentDeliveryService.supportsPush(mcp)).thenReturn(false);

        routerService.routeTrigger(USER, trigger);

        verify(agentRunRepository, never()).save(any());
        verify(agentDeliveryService, never()).deliverTrigger(any(), any(), any(), any());
    }

    @Test
    @DisplayName("агент с push-транспортом получает ран и доставку")
    void pushableAgentIsARecipient() {
        Agent centrifugo = agent(AgentType.CENTRIFUGO);
        when(agentRepository.findBoundToConnection(USER, CONNECTION)).thenReturn(List.of(centrifugo));
        when(agentDeliveryService.supportsPush(centrifugo)).thenReturn(true);

        routerService.routeTrigger(USER, trigger);

        verify(agentRunRepository).save(any(AgentRun.class));
        verify(agentDeliveryService).deliverTrigger(any(), eq(trigger), any(), any());
    }
}
