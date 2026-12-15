package ru.agimate.controlapi.service.channel;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.controlapi.controller.manage.dto.session.ToolCallDescriptor;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentSession;
import ru.agimate.controlapi.database.entities.TriggerLog;
import ru.agimate.controlapi.database.entities.AgentRun;
import ru.agimate.controlapi.database.enums.ChannelSessionMessageKind;
import ru.agimate.controlapi.database.enums.RunStatus;
import ru.agimate.controlapi.database.repositories.ChannelSessionMessageRepository;
import ru.agimate.controlapi.database.repositories.AgentRunRepository;
import ru.agimate.controlapi.service.AgentRunTurnService;
import ru.agimate.controlapi.service.channel.handler.ChannelMessageLog;
import ru.agimate.controlapi.service.channel.handler.ChannelMessageLogResolver;
import ru.agimate.controlapi.service.channel.handler.dto.OutboundMessage;
import ru.agimate.controlapi.service.trigger.ChannelInfo;
import ru.agimate.controlapi.service.trigger.Channels;
import ru.agimate.controlapi.service.session.AgentSessionService;
import ru.agimate.controlapi.service.trigger.RunFinished;
import ru.agimate.controlapi.service.trigger.ChannelsCodec;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import ru.agimate.controlapi.realtime.RealtimeEvent.SessionToolCallUpdated;
import ru.agimate.controlapi.realtime.RealtimePublisher;
import ru.agimate.controlapi.service.view.SessionToolCallService;
import ru.agimate.controlapi.service.dto.MessageError;
import ru.agimate.controlapi.service.dto.ToolTurnRecord;
import ru.agimate.common.rest.error.NotFoundStatusException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("MessageLogService")
class MessageLogServiceTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID TRIGGER_ID = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final UUID PROMPT_CHANNEL = UUID.randomUUID();
    private static final UUID PROGRESS_CHANNEL = UUID.randomUUID();

    @Mock private AgentRunRepository agentRunRepository;
    @Mock private ChannelSessionMessageRepository messageRepository;
    @Mock private ChannelMessageOutboundService outboundService;
    @Mock private InboundTextResolver inboundTextResolver;
    @Mock private AgentRunTurnService turnService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private AgentSessionService agentSessionService;
    @Mock private ChannelMessageLogResolver channelMessageLogResolver;
    @Mock private ChannelMessageLog channelMessageLog;
    @Mock private SessionToolCallService sessionToolCallService;
    @Mock private RealtimePublisher realtime;

    private MessageLogService service;

    @BeforeEach
    void setUp() {
        service = new MessageLogService(
                new MessageLogPersistence(agentRunRepository, messageRepository, inboundTextResolver, turnService,
                        eventPublisher, agentSessionService, channelMessageLogResolver),
                outboundService, sessionToolCallService, realtime);
        // A channel without its own message log is the default in these tests; the webchat case overrides it.
        lenient().when(agentSessionService.getById(any())).thenReturn(
                AgentSession.builder().connectorCode("telegram").build());
    }

    private AgentRun run(UUID sessionId, Channels channels) {
        AgentRun run = AgentRun.builder()
                .agent(Agent.builder().id(AGENT_ID).userId(USER_ID).build())
                .triggerLog(TriggerLog.builder()
                        .connectorCode("webchat")
                        .connectionId(UUID.randomUUID().toString())
                        .externalId("evt-1")
                        .name("message_received")
                        .input(Map.of("text", "hi"))
                        .build())
                .destination("GENERIC")
                .sessionId(sessionId)
                .channels(ChannelsCodec.toMap(channels))
                .build();
        run.setId(TRIGGER_ID);
        when(agentRunRepository.findById(TRIGGER_ID)).thenReturn(Optional.of(run));
        return run;
    }

    private static Channels dialogueChannels() {
        ChannelInfo prompt = new ChannelInfo(PROMPT_CHANNEL, SESSION_ID, null);
        ChannelInfo progress = new ChannelInfo(PROGRESS_CHANNEL, SESSION_ID, null);
        return new Channels(prompt, progress, null);
    }

    @Nested
    @DisplayName("Запись")
    class Persistence {

        @Test
        @DisplayName("INBOUND: каноника из канала, trigger_input из trigger_log, доставки нет")
        void inboundAck() {
            run(SESSION_ID, dialogueChannels());
            when(inboundTextResolver.resolveText(eq(PROMPT_CHANNEL), any())).thenReturn(Optional.of("hi"));
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(),
                    anyString(), isNull(), anyString(), anyString(), isNull(), isNull())).thenReturn(1);

            var result = service.save(AGENT_ID, TRIGGER_ID, 0,
                    ChannelSessionMessageKind.INBOUND, null, "");

            assertFalse(result.duplicate());
            verify(messageRepository).insertIgnoreConflict(eq(SESSION_ID), eq(AGENT_ID), eq(TRIGGER_ID),
                    eq(0), eq("INBOUND"), isNull(), eq("hi"), contains("\"text\""), isNull(), isNull());
            verifyNoInteractions(outboundService);
        }

        @Test
        @DisplayName("INBOUND рана события: trigger_input не пишется — событие не становится последним входом разговора")
        void eventInboundKeepsNoTriggerInput() {
            run(SESSION_ID, new Channels(null, null, new ChannelInfo(PROMPT_CHANNEL, SESSION_ID, null)));
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(),
                    anyString(), isNull(), anyString(), isNull(), isNull(), isNull())).thenReturn(1);

            service.save(AGENT_ID, TRIGGER_ID, 0, ChannelSessionMessageKind.INBOUND, null, "");

            verify(messageRepository).insertIgnoreConflict(eq(SESSION_ID), eq(AGENT_ID), eq(TRIGGER_ID),
                    eq(0), eq("INBOUND"), isNull(), contains("\"text\""), isNull(), isNull(), isNull());
        }

        @Test
        @DisplayName("повтор (run_id, seq) → duplicate=true")
        void duplicate() {
            run(SESSION_ID, dialogueChannels());
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(),
                    anyString(), anyString(), anyString(), isNull(), isNull(), isNull())).thenReturn(0);

            var result = service.save(AGENT_ID, TRIGGER_ID, 3,
                    ChannelSessionMessageKind.PROGRESS, "TOOL_CALL", "🔧 get_tasks");

            assertTrue(result.duplicate());
            // Progress changes no status, so the chat list has nothing to redraw.
            verify(agentSessionService, never()).runStateChanged(any());
        }

        @Test
        @DisplayName("канальный ANSWER: пишет result на ран и вердикт журнала ходов")
        void answerCompletesRun() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(),
                    anyString(), isNull(), anyString(), isNull(), isNull(), isNull())).thenReturn(1);

            service.save(AGENT_ID, TRIGGER_ID, 5, ChannelSessionMessageKind.ANSWER, null, "done");

            assertEquals("done", run.getResult());
            // The session's upkeep is decided here, after the answer.
            verify(eventPublisher).publishEvent(new RunFinished(TRIGGER_ID, AGENT_ID, USER_ID, SESSION_ID));
            // The finish takes «working now» off the chat list.
            verify(agentSessionService).runStateChanged(SESSION_ID);
        }

        @Test
        @DisplayName("TOOL_CALL: в проекцию едут только идентификаторы вызовов, сами вызовы — нет")
        void toolCallIdsProjected() {
            run(SESSION_ID, dialogueChannels());
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(), anyString(), anyString(),
                    anyString(), any(), anyString(), any())).thenReturn(1);

            service.save(AGENT_ID, TRIGGER_ID, 2, ChannelSessionMessageKind.PROGRESS, "TOOL_CALL",
                    "\uD83D\uDD27 get_memory",
                    new ToolTurnRecord("", List.of(new ToolTurnRecord.Call("c1", "get_memory", "{\"q\":1}")), List.of()));

            var idsJson = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(messageRepository).insertIgnoreConflict(eq(SESSION_ID), eq(AGENT_ID), eq(TRIGGER_ID), eq(2),
                    eq("PROGRESS"), eq("TOOL_CALL"), eq("\uD83D\uDD27 get_memory"), isNull(), idsJson.capture(), isNull());
            assertEquals("[\"c1\"]", idsJson.getValue());
        }

        @Test
        @DisplayName("TOOL_RESULT: в хранилище ничего, вью получает сигнал с дескрипторами")
        void toolResultSignalsViews() {
            run(SESSION_ID, dialogueChannels());
            ToolCallDescriptor plain = new ToolCallDescriptor("c1", "get_memory", "conn-1", null);
            ToolCallDescriptor view = new ToolCallDescriptor("c2", "show_memory", "conn-2",
                    "ui://persist-memory/memory");
            when(sessionToolCallService.describe(USER_ID, AGENT_ID, SESSION_ID, List.of("c1", "c2")))
                    .thenReturn(Optional.of(Map.of("c1", plain, "c2", view)));

            service.save(AGENT_ID, TRIGGER_ID, 3, ChannelSessionMessageKind.PROGRESS, "TOOL_RESULT", "",
                    new ToolTurnRecord("", List.of(), List.of(
                            new ToolTurnRecord.Result("c1", "get_memory", "{}", false, null),
                            new ToolTurnRecord.Result("c2", "show_memory", "{}", false, null))));

            verifyNoInteractions(messageRepository);
            verifyNoInteractions(outboundService);
            verify(realtime).publish(new SessionToolCallUpdated(
                    USER_ID, AGENT_ID, SESSION_ID, List.of("c1", "c2"), List.of(plain, view)));
        }

        @Test
        @DisplayName("резолв не удался — событие уходит с toolCalls = null: старый путь фронта остаётся")
        void unresolvedSignalCarriesNull() {
            run(SESSION_ID, dialogueChannels());
            when(sessionToolCallService.describe(USER_ID, AGENT_ID, SESSION_ID, List.of("c1")))
                    .thenReturn(Optional.empty());

            service.save(AGENT_ID, TRIGGER_ID, 3, ChannelSessionMessageKind.PROGRESS, "TOOL_RESULT", "",
                    new ToolTurnRecord("", List.of(), List.of(
                            new ToolTurnRecord.Result("c1", "get_memory", "{}", false, null))));

            verify(realtime).publish(new SessionToolCallUpdated(
                    USER_ID, AGENT_ID, SESSION_ID, List.of("c1"), null));
        }

        @Test
        @DisplayName("TOOL_CALL — не сигнал: дескрипторы приходят только с результатами")
        void toolCallIsNotASignal() {
            run(SESSION_ID, dialogueChannels());
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(), anyString(), anyString(),
                    anyString(), any(), anyString(), any())).thenReturn(1);

            service.save(AGENT_ID, TRIGGER_ID, 2, ChannelSessionMessageKind.PROGRESS, "TOOL_CALL",
                    "🔧 get_memory",
                    new ToolTurnRecord("", List.of(new ToolTurnRecord.Call("c1", "get_memory", "{}")), List.of()));

            verifyNoInteractions(sessionToolCallService);
            verifyNoInteractions(realtime);
        }

        @Test
        @DisplayName("TOOL_RESULT без toolTurn — сигнала нет")
        void toolResultWithoutTurnIsNotASignal() {
            run(SESSION_ID, dialogueChannels());

            service.save(AGENT_ID, TRIGGER_ID, 3, ChannelSessionMessageKind.PROGRESS, "TOOL_RESULT", "");

            verifyNoInteractions(sessionToolCallService);
            verifyNoInteractions(realtime);
        }

        @Test
        @DisplayName("ран без сессии — сигнала нет: разговора, которому он адресован, не существует")
        void noSessionNoSignal() {
            run(null, null);

            service.save(AGENT_ID, TRIGGER_ID, 3, ChannelSessionMessageKind.PROGRESS, "TOOL_RESULT", "",
                    new ToolTurnRecord("", List.of(), List.of(
                            new ToolTurnRecord.Result("c1", "get_memory", "{}", false, null))));

            verifyNoInteractions(sessionToolCallService);
            verifyNoInteractions(realtime);
        }

        @Test
        @DisplayName("повтор TOOL_RESULT публикует сигнал снова — доставка at-least-once")
        void replayPublishesAgain() {
            run(SESSION_ID, dialogueChannels());
            when(sessionToolCallService.describe(USER_ID, AGENT_ID, SESSION_ID, List.of("c1")))
                    .thenReturn(Optional.of(Map.of()));
            ToolTurnRecord turn = new ToolTurnRecord("", List.of(), List.of(
                    new ToolTurnRecord.Result("c1", "get_memory", "{}", false, null)));

            service.save(AGENT_ID, TRIGGER_ID, 3, ChannelSessionMessageKind.PROGRESS, "TOOL_RESULT", "", turn);
            service.save(AGENT_ID, TRIGGER_ID, 3, ChannelSessionMessageKind.PROGRESS, "TOOL_RESULT", "", turn);

            verify(realtime, times(2)).publish(any(SessionToolCallUpdated.class));
        }

        @Test
        @DisplayName("пустая PROGRESS-строка (TOOL_RESULT) не пишется в проекцию и не доставляется")
        void blankProgressIsNotStored() {
            run(SESSION_ID, dialogueChannels());

            service.save(AGENT_ID, TRIGGER_ID, 2, ChannelSessionMessageKind.PROGRESS, "TOOL_RESULT", "");

            verifyNoInteractions(messageRepository);
            verifyNoInteractions(outboundService);
        }

        @Test
        @DisplayName("канал со своим логом: в CSM не пишем, RunFinished всё равно публикуется")
        void ownMessageLogSkipsProjection() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            when(agentSessionService.getById(SESSION_ID)).thenReturn(
                    AgentSession.builder().id(SESSION_ID).connectorCode("webchat").build());
            when(channelMessageLogResolver.find(any())).thenReturn(Optional.of(channelMessageLog));

            service.save(AGENT_ID, TRIGGER_ID, 5, ChannelSessionMessageKind.ANSWER, null, "done");

            assertEquals("done", run.getResult());
            verifyNoInteractions(messageRepository);
            verify(eventPublisher).publishEvent(new RunFinished(TRIGGER_ID, AGENT_ID, USER_ID, SESSION_ID));
        }

        @Test
        @DisplayName("ANSWER: журнал ходов проверяется один раз, результат остаётся на ране")
        void answerStampsLedgerVerdict() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(),
                    anyString(), isNull(), anyString(), isNull(), isNull(), isNull())).thenReturn(1);
            when(turnService.isLedgerIntact(TRIGGER_ID)).thenReturn(false);

            service.save(AGENT_ID, TRIGGER_ID, 5, ChannelSessionMessageKind.ANSWER, null, "done");

            assertFalse(run.isTurnsIntact());
        }

        @Test
        @DisplayName("канальный ERROR: error пишется на ран (не только в историю)")
        void channelErrorRecordsOnRun() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(),
                    anyString(), isNull(), anyString(), isNull(), isNull(), isNull())).thenReturn(1);

            service.save(AGENT_ID, TRIGGER_ID, 6, ChannelSessionMessageKind.ERROR, null, "boom");

            assertEquals("boom", run.getError());
        }

        @Test
        @DisplayName("ERROR с дескриптором: JSON ошибки пишется в проекцию")
        void errorProjected() {
            run(SESSION_ID, dialogueChannels());
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(), anyString(), isNull(),
                    anyString(), isNull(), isNull(), anyString())).thenReturn(1);
            MessageError error = new MessageError("plan.quota_exceeded", Map.of("window", "FIVE_HOURS"));

            service.save(AGENT_ID, TRIGGER_ID, 4, ChannelSessionMessageKind.ERROR, null, "лимит", null, error);

            var errorJson = org.mockito.ArgumentCaptor.forClass(String.class);
            verify(messageRepository).insertIgnoreConflict(eq(SESSION_ID), eq(AGENT_ID), eq(TRIGGER_ID), eq(4),
                    eq("ERROR"), isNull(), eq("лимит"), isNull(), isNull(), errorJson.capture());
            assertTrue(errorJson.getValue().contains("\"code\":\"plan.quota_exceeded\""));
            assertTrue(errorJson.getValue().contains("\"window\":\"FIVE_HOURS\""));
        }

        @Test
        @DisplayName("не-ERROR вид игнорирует дескриптор: в проекцию и доставку он не попадает")
        void nonErrorKindIgnoresDescriptor() {
            run(SESSION_ID, dialogueChannels());
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(), anyString(), isNull(),
                    anyString(), isNull(), isNull(), isNull())).thenReturn(1);

            service.save(AGENT_ID, TRIGGER_ID, 5, ChannelSessionMessageKind.ANSWER, null, "ответ", null,
                    new MessageError("plan.quota_exceeded", Map.of("window", "FIVE_HOURS")));

            verify(messageRepository).insertIgnoreConflict(eq(SESSION_ID), eq(AGENT_ID), eq(TRIGGER_ID), eq(5),
                    eq("ANSWER"), isNull(), eq("ответ"), isNull(), isNull(), isNull());
        }

        @Test
        @DisplayName("ран без каналов: ANSWER → result, ERROR → error; сессия есть, но проекции нет")
        void runWithoutChannels() {
            // Сессия коннекшена у такого рана есть всегда — признак «канальный» даёт снапшот каналов,
            // а не её наличие; иначе события коннекторов поехали бы в историю чата.
            AgentRun run = run(SESSION_ID, null);

            service.save(AGENT_ID, TRIGGER_ID, 1, ChannelSessionMessageKind.ANSWER, null, "done");
            assertEquals("done", run.getResult());

            service.save(AGENT_ID, TRIGGER_ID, 2, ChannelSessionMessageKind.ERROR, null, "boom");
            assertEquals("boom", run.getError());

            verifyNoInteractions(messageRepository);
            verifyNoInteractions(outboundService);
        }
    }

    @Nested
    @DisplayName("Доставка (проекция записи)")
    class Delivery {

        @BeforeEach
        void stubInsert() {
            when(messageRepository.insertIgnoreConflict(any(), any(), any(), anyInt(),
                    anyString(), any(), anyString(), any(), any(), any())).thenReturn(1);
        }

        @Test
        @DisplayName("PROGRESS → progress-канал, stream=progress, детерминированный messageId")
        void progressRouting() {
            run(SESSION_ID, dialogueChannels());

            service.save(AGENT_ID, TRIGGER_ID, 1, ChannelSessionMessageKind.PROGRESS, "TEXT", "thinking...");
            service.save(AGENT_ID, TRIGGER_ID, 1, ChannelSessionMessageKind.PROGRESS, "TEXT", "thinking...");

            // Оба вызова (ретрай) шлют один и тот же messageId — дедуп downstream.
            verify(outboundService, org.mockito.Mockito.times(2)).send(eq(AGENT_ID), eq(new ChannelInfo(PROGRESS_CHANNEL, SESSION_ID, null)),
                    any(OutboundMessage.class),
                    eq(UUID.nameUUIDFromBytes(("agimate-msglog:" + TRIGGER_ID + ":1")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString()),
                    eq("progress"), eq("TEXT"), eq(TRIGGER_ID), eq(java.util.List.of()));
        }

        @Test
        @DisplayName("TOOL_CALL: идентификаторы вызовов уезжают в канал — по ним монтируется inline-вью")
        void toolCallLineCarriesItsCallIds() {
            run(SESSION_ID, dialogueChannels());

            service.save(AGENT_ID, TRIGGER_ID, 2, ChannelSessionMessageKind.PROGRESS, "TOOL_CALL",
                    "\uD83D\uDD27 get_memory\n\uD83D\uDD27 get_memory_notes",
                    new ToolTurnRecord("", List.of(
                            new ToolTurnRecord.Call("c1", "get_memory", "{}"),
                            new ToolTurnRecord.Call("c2", "get_memory_notes", "{}")), List.of()));

            verify(outboundService).send(eq(AGENT_ID), eq(new ChannelInfo(PROGRESS_CHANNEL, SESSION_ID, null)),
                    any(OutboundMessage.class), anyString(), eq("progress"), eq("TOOL_CALL"),
                    eq(TRIGGER_ID), eq(List.of("c1", "c2")));
        }

        @Test
        @DisplayName("ERROR с дескриптором доставляется с ним")
        void errorDescriptorDelivered() {
            run(SESSION_ID, dialogueChannels());
            MessageError error = new MessageError("plan.quota_exceeded", Map.of("window", "FIVE_HOURS"));

            service.save(AGENT_ID, TRIGGER_ID, 4, ChannelSessionMessageKind.ERROR, null, "лимит", null, error);

            var captured = org.mockito.ArgumentCaptor.forClass(OutboundMessage.class);
            verify(outboundService).send(eq(AGENT_ID), eq(new ChannelInfo(PROGRESS_CHANNEL, SESSION_ID, null)),
                    captured.capture(), anyString(), eq("error"), isNull(), eq(TRIGGER_ID), eq(List.of()));
            assertEquals(error, captured.getValue().error());
        }

        @Test
        @DisplayName("ANSWER без answer-канала фолбэчится на prompt")
        void answerFallsBackToPrompt() {
            run(SESSION_ID, dialogueChannels());

            service.save(AGENT_ID, TRIGGER_ID, 4, ChannelSessionMessageKind.ANSWER, null, "done");

            verify(outboundService).send(eq(AGENT_ID), eq(new ChannelInfo(PROMPT_CHANNEL, SESSION_ID, null)),
                    any(OutboundMessage.class), anyString(), eq("answer"), isNull(), eq(TRIGGER_ID), eq(java.util.List.of()));
        }

        @Test
        @DisplayName("PROGRESS без progress-канала — только история, доставки нет")
        void progressWithoutChannel() {
            run(SESSION_ID, new Channels(new ChannelInfo(PROMPT_CHANNEL, SESSION_ID, null), null, null));

            service.save(AGENT_ID, TRIGGER_ID, 2, ChannelSessionMessageKind.PROGRESS, "TEXT", "line");

            verify(outboundService, never()).send(any(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("сбой доставки (канал удалён mid-run) не роняет запись — history-only")
        void deliveryFailureDoesNotFailSave() {
            run(SESSION_ID, dialogueChannels());
            when(outboundService.send(any(), any(), any(), any(), any(), any(), any(), any()))
                    .thenThrow(new NotFoundStatusException("Channel not found"));

            var result = service.save(AGENT_ID, TRIGGER_ID, 4, ChannelSessionMessageKind.ANSWER, null, "done");

            assertFalse(result.duplicate());
            verify(messageRepository).insertIgnoreConflict(eq(SESSION_ID), eq(AGENT_ID), eq(TRIGGER_ID),
                    eq(4), eq("ANSWER"), isNull(), eq("done"), isNull(), isNull(), isNull());
        }
    }

    @Nested
    @DisplayName("Статус рана (проекция потока SaveMessage)")
    class StatusProjection {

        @BeforeEach
        void stubInsert() {
            org.mockito.Mockito.lenient().when(messageRepository.insertIgnoreConflict(any(), any(), any(),
                    anyInt(), anyString(), any(), anyString(), any(), any(), any())).thenReturn(1);
        }

        @Test
        @DisplayName("INBOUND → RUNNING (+ last_activity_at), ANSWER → DONE, ERROR → FAILED")
        void transitions() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            when(inboundTextResolver.resolveText(any(), any())).thenReturn(Optional.of("hi"));

            service.save(AGENT_ID, TRIGGER_ID, 0, ChannelSessionMessageKind.INBOUND, null, "");
            assertEquals(RunStatus.RUNNING, run.getStatus());
            assertNotNull(run.getLastActivityAt());

            service.save(AGENT_ID, TRIGGER_ID, 3, ChannelSessionMessageKind.ANSWER, null, "done");
            assertEquals(RunStatus.DONE, run.getStatus());
        }

        @Test
        @DisplayName("ERROR терминален; терминальный статус реплеем не откатывается")
        void terminalIsSticky() {
            AgentRun run = run(SESSION_ID, dialogueChannels());

            service.save(AGENT_ID, TRIGGER_ID, 2, ChannelSessionMessageKind.ERROR, null, "boom");
            assertEquals(RunStatus.FAILED, run.getStatus());

            // Реплей INBOUND после финиша не воскрешает ран.
            when(inboundTextResolver.resolveText(any(), any())).thenReturn(Optional.of("hi"));
            service.save(AGENT_ID, TRIGGER_ID, 0, ChannelSessionMessageKind.INBOUND, null, "");
            assertEquals(RunStatus.FAILED, run.getStatus());
        }

        @Test
        @DisplayName("PROGRESS статус не меняет, но продлевает активность")
        void progressTouchesOnly() {
            AgentRun run = run(SESSION_ID, dialogueChannels());

            service.save(AGENT_ID, TRIGGER_ID, 1, ChannelSessionMessageKind.PROGRESS, "TEXT", "step");

            assertEquals(RunStatus.ENQUEUED, run.getStatus());
            assertNotNull(run.getLastActivityAt());
        }
    }

    @Nested
    @DisplayName("отмена")
    class Cancellation {

        @Test
        @DisplayName("терминальный ANSWER при запрошенной отмене → CANCELLED, не DONE")
        void answerAfterCancelRequestLandsCancelled() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            run.setStatus(RunStatus.RUNNING);
            run.setCancelRequestedAt(LocalDateTime.now());

            service.save(AGENT_ID, TRIGGER_ID, 3, ChannelSessionMessageKind.ANSWER, null, "остановлено");

            assertEquals(RunStatus.CANCELLED, run.getStatus());
            // Уход за сессией планируется только после ответа, дошедшего до DONE.
            verify(eventPublisher, never()).publishEvent(any(RunFinished.class));
        }

        @Test
        @DisplayName("отменённый в очереди ран терминален уже на своём ack — дальше записей не будет")
        void queuedRunIsTerminalAtItsAck() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            run.setCancelRequestedAt(LocalDateTime.now());

            service.save(AGENT_ID, TRIGGER_ID, 0, ChannelSessionMessageKind.INBOUND, null, "");

            assertEquals(RunStatus.CANCELLED, run.getStatus());
        }

        @Test
        @DisplayName("ран успел закончиться сам → DONE, гонка разрешается по факту")
        void answerWithoutCancelRequestLandsDone() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            run.setStatus(RunStatus.RUNNING);

            service.save(AGENT_ID, TRIGGER_ID, 3, ChannelSessionMessageKind.ANSWER, null, "готово");

            assertEquals(RunStatus.DONE, run.getStatus());
        }

        @Test
        @DisplayName("флаг отмены уезжает воркеру в ответе SaveMessage — это и есть весь транспорт сигнала")
        void cancellationRidesBackOnTheAnswer() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            run.setCancelRequestedAt(LocalDateTime.now());

            MessageLogService.SaveResult result = service.save(AGENT_ID, TRIGGER_ID, 0,
                    ChannelSessionMessageKind.INBOUND, null, "");

            assertTrue(result.cancelled());
        }

        @Test
        @DisplayName("без запроса отмены флаг не поднят")
        void noFlagWithoutRequest() {
            run(SESSION_ID, dialogueChannels());

            MessageLogService.SaveResult result = service.save(AGENT_ID, TRIGGER_ID, 0,
                    ChannelSessionMessageKind.INBOUND, null, "");

            assertFalse(result.cancelled());
        }
    }

    @Nested
    @DisplayName("стиринг (решение на seq 0)")
    class Steering {

        private final UUID mainRunId = UUID.randomUUID();

        private AgentRun steeredRun(RunStatus mainStatus, boolean confirmed) {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            run.setMainRunId(mainRunId);
            if (confirmed) {
                run.setSteeredAt(LocalDateTime.now());
            }
            if (mainStatus != null) {
                when(agentRunRepository.findStatusById(mainRunId)).thenReturn(Optional.of(mainStatus));
            }
            return run;
        }

        @Test
        @DisplayName("поглощение подтверждено, main DONE → STEERED, флаг уезжает воркеру")
        void confirmedWithDoneMainStandsAside() {
            AgentRun run = steeredRun(RunStatus.DONE, true);

            MessageLogService.SaveResult result = service.save(AGENT_ID, TRIGGER_ID, 0,
                    ChannelSessionMessageKind.INBOUND, null, "");

            assertTrue(result.steered());
            assertEquals(RunStatus.STEERED, run.getStatus());
        }

        @Test
        @DisplayName("main CANCELLED — стоп накрыл и поглощённое сообщение → STEERED")
        void confirmedWithCancelledMainStandsAside() {
            AgentRun run = steeredRun(RunStatus.CANCELLED, true);

            MessageLogService.SaveResult result = service.save(AGENT_ID, TRIGGER_ID, 0,
                    ChannelSessionMessageKind.INBOUND, null, "");

            assertTrue(result.steered());
            assertEquals(RunStatus.STEERED, run.getStatus());
        }

        @Test
        @DisplayName("main FAILED — ответа не было, ран работает как обычно")
        void failedMainMeansTheRunExecutes() {
            AgentRun run = steeredRun(RunStatus.FAILED, true);

            MessageLogService.SaveResult result = service.save(AGENT_ID, TRIGGER_ID, 0,
                    ChannelSessionMessageKind.INBOUND, null, "");

            assertFalse(result.steered());
            assertEquals(RunStatus.RUNNING, run.getStatus());
        }

        @Test
        @DisplayName("захват без подтверждения (ответ ClaimSteering потерян) → ран работает, сообщение не теряется")
        void unconfirmedClaimMeansTheRunExecutes() {
            AgentRun run = steeredRun(null, false);

            MessageLogService.SaveResult result = service.save(AGENT_ID, TRIGGER_ID, 0,
                    ChannelSessionMessageKind.INBOUND, null, "");

            assertFalse(result.steered());
            assertEquals(RunStatus.RUNNING, run.getStatus());
        }

        @Test
        @DisplayName("отмена сильнее стиринга: оба факта → CANCELLED")
        void cancellationWinsOverSteering() {
            AgentRun run = steeredRun(RunStatus.DONE, true);
            run.setCancelRequestedAt(LocalDateTime.now());

            MessageLogService.SaveResult result = service.save(AGENT_ID, TRIGGER_ID, 0,
                    ChannelSessionMessageKind.INBOUND, null, "");

            assertTrue(result.cancelled());
            assertEquals(RunStatus.CANCELLED, run.getStatus());
        }

        @Test
        @DisplayName("STEERED терминален: реплей ack'а статус не откатывает")
        void steeredIsSticky() {
            AgentRun run = run(SESSION_ID, dialogueChannels());
            run.setStatus(RunStatus.STEERED);

            service.save(AGENT_ID, TRIGGER_ID, 0, ChannelSessionMessageKind.INBOUND, null, "");

            assertEquals(RunStatus.STEERED, run.getStatus());
        }
    }

    @Test
    @DisplayName("ран чужого агента → BadRequest")
    void foreignRun() {
        run(SESSION_ID, dialogueChannels());
        assertThrows(BadRequestStatusException.class,
                () -> service.save(UUID.randomUUID(), TRIGGER_ID, 0,
                        ChannelSessionMessageKind.INBOUND, null, ""));
    }
}
