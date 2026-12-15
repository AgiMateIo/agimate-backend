package ru.agimate.controlapi.service.webchat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import ru.agimate.controlapi.database.enums.WebchatMessageDirection;
import ru.agimate.controlapi.database.repositories.WebchatMessageRepository;
import ru.agimate.controlapi.realtime.RealtimeEvent.WebchatMessageRecorded;
import ru.agimate.controlapi.realtime.RealtimePublisher;
import ru.agimate.controlapi.service.channel.handler.dto.Part;
import ru.agimate.controlapi.service.dto.MessageError;
import ru.agimate.controlapi.service.session.AgentSessionService;
import ru.agimate.controlapi.storage.FileIds;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("WebchatMessagePublisher")
class WebchatMessagePublisherTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID CHANNEL_ID = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();

    @Mock private WebchatMessageRepository webchatMessageRepository;
    @Mock private RealtimePublisher realtime;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private AgentSessionService agentSessionService;

    @InjectMocks private WebchatMessagePublisher publisher;

    @Test
    @DisplayName("ответ агента поднимает событие для пуша, эхо пользователя и progress — нет")
    void pushEventOnlyForAnswers() {
        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.AGENT, "answer", "m1", "готово", null);
        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.AGENT, "progress", "m2", "думаю", null);
        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.USER, null, "m3", "привет", null);

        var captor = ArgumentCaptor.forClass(WebchatAgentMessageEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertEquals(SESSION_ID, captor.getValue().sessionId());
        assertEquals("m1", captor.getValue().messageId());
        assertEquals("готово", captor.getValue().text());
    }

    @Test
    @DisplayName("строку сессии двигают ответ и своё сообщение, progress — нет")
    void sessionChangedForAnswersAndEcho() {
        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.AGENT, "answer", "m1", "готово", null);
        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.AGENT, "progress", "m2", "думаю", null);
        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.USER, null, "m3", "привет", null);

        verify(agentSessionService, times(2)).messageRecorded(SESSION_ID);
    }

    @Test
    @DisplayName("без вложений: parts null и в строке, и в событии")
    void noParts() {
        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.USER, null, "m1", "привет", null);

        verify(webchatMessageRepository).insertIgnoreConflict(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                "USER", null, "m1", "привет", null, null, null);
        assertNull(capturedEvent().parts());
        assertNull(capturedEvent().toolCallIds());
    }

    @Test
    @DisplayName("вложение: и строка, и событие хранят fileId без url — ссылку подписывают при отправке")
    void partsStoredWithoutUrl() {
        String fileId = FileIds.external(UUID.randomUUID());

        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.AGENT, "answer", "m2", "вот скриншот",
                List.of(new Part("image", fileId, 1, "image/png", 42, Map.of())));

        ArgumentCaptor<String> partsJson = ArgumentCaptor.forClass(String.class);
        verify(webchatMessageRepository).insertIgnoreConflict(eq(USER_ID), eq(AGENT_ID), eq(CHANNEL_ID),
                eq(SESSION_ID), eq("AGENT"), eq("answer"), eq("m2"), eq("вот скриншот"),
                partsJson.capture(), isNull(), isNull());
        assertTrue(partsJson.getValue().contains("\"fileId\":\"" + fileId + "\""));
        assertFalse(partsJson.getValue().contains("url"));

        WebchatMessageRecorded event = capturedEvent();
        assertEquals(1, event.parts().size());
        assertEquals(fileId, event.parts().get(0).get("fileId"));
        assertFalse(event.parts().get(0).containsKey("url"));
    }

    @Test
    @DisplayName("повтор доставки (строка уже есть) — событие публикуется снова, клиент уберёт дубль")
    void replayRepublishes() {
        when(webchatMessageRepository.insertIgnoreConflict(any(), any(), any(), any(), anyString(), any(),
                anyString(), any(), any(), any(), any())).thenReturn(0);

        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.AGENT, "answer", "m3", "готово", null);

        assertEquals("m3", capturedEvent().messageId());
    }

    @Test
    @DisplayName("TOOL_CALL: идентификаторы вызовов хранятся в строке и едут в событие")
    void toolCallIdsStored() {
        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.AGENT, "progress", "m5", "\uD83D\uDD27 get_memory", null,
                List.of("c1", "c2"));

        ArgumentCaptor<String> idsJson = ArgumentCaptor.forClass(String.class);
        verify(webchatMessageRepository).insertIgnoreConflict(eq(USER_ID), eq(AGENT_ID), eq(CHANNEL_ID),
                eq(SESSION_ID), eq("AGENT"), eq("progress"), eq("m5"), eq("\uD83D\uDD27 get_memory"),
                isNull(), idsJson.capture(), isNull());
        assertEquals("[\"c1\",\"c2\"]", idsJson.getValue());
        assertEquals(List.of("c1", "c2"), capturedEvent().toolCallIds());
    }

    @Test
    @DisplayName("\u0434\u0435\u0441\u043A\u0440\u0438\u043F\u0442\u043E\u0440 \u043E\u0448\u0438\u0431\u043A\u0438 \u043F\u0438\u0448\u0435\u0442\u0441\u044F JSON \u0432 \u0441\u0442\u0440\u043E\u043A\u0443 \u0438 \u0435\u0434\u0435\u0442 \u0432 \u0441\u043E\u0431\u044B\u0442\u0438\u0435; \u043F\u0443\u0448-\u0441\u043E\u0431\u044B\u0442\u0438\u0435 \u2014 \u0442\u043E\u043B\u044C\u043A\u043E \u0442\u0435\u043A\u0441\u0442")
    void errorStoredAndPublished() {
        MessageError error = new MessageError("plan.quota_exceeded", Map.of("window", "FIVE_HOURS"));

        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.AGENT, "error", "m6", "\u043B\u0438\u043C\u0438\u0442 \u0438\u0441\u0447\u0435\u0440\u043F\u0430\u043D", null, null, error);

        ArgumentCaptor<String> errorJson = ArgumentCaptor.forClass(String.class);
        verify(webchatMessageRepository).insertIgnoreConflict(eq(USER_ID), eq(AGENT_ID), eq(CHANNEL_ID),
                eq(SESSION_ID), eq("AGENT"), eq("error"), eq("m6"), eq("\u043B\u0438\u043C\u0438\u0442 \u0438\u0441\u0447\u0435\u0440\u043F\u0430\u043D"),
                isNull(), isNull(), errorJson.capture());
        assertTrue(errorJson.getValue().contains("\"code\":\"plan.quota_exceeded\""));
        assertEquals(error, capturedEvent().error());

        var pushEvent = ArgumentCaptor.forClass(WebchatAgentMessageEvent.class);
        verify(eventPublisher).publishEvent(pushEvent.capture());
        assertEquals(new WebchatAgentMessageEvent(USER_ID, AGENT_ID, SESSION_ID, "m6", "\u043B\u0438\u043C\u0438\u0442 \u0438\u0441\u0447\u0435\u0440\u043F\u0430\u043D"),
                pushEvent.getValue());
    }

    @Test
    @DisplayName("дескриптор ошибки у не-error потока отбрасывается: в строке и событии null")
    void errorIgnoredForNonErrorStream() {
        MessageError error = new MessageError("plan.quota_exceeded", Map.of("window", "FIVE_HOURS"));

        publisher.record(USER_ID, AGENT_ID, CHANNEL_ID, SESSION_ID,
                WebchatMessageDirection.AGENT, "answer", "m7", "готово", null, null, error);

        verify(webchatMessageRepository).insertIgnoreConflict(eq(USER_ID), eq(AGENT_ID), eq(CHANNEL_ID),
                eq(SESSION_ID), eq("AGENT"), eq("answer"), eq("m7"), eq("готово"),
                isNull(), isNull(), isNull());
        assertNull(capturedEvent().error());

        var pushEvent = ArgumentCaptor.forClass(WebchatAgentMessageEvent.class);
        verify(eventPublisher).publishEvent(pushEvent.capture());
        assertEquals("m7", pushEvent.getValue().messageId());
    }

    private WebchatMessageRecorded capturedEvent() {
        ArgumentCaptor<WebchatMessageRecorded> event = ArgumentCaptor.forClass(WebchatMessageRecorded.class);
        verify(realtime).publish(event.capture());
        return event.getValue();
    }
}
