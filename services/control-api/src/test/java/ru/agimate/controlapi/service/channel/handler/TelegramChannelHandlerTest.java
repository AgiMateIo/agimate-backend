package ru.agimate.controlapi.service.channel.handler;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.util.JsonUtils;
import ru.agimate.controlapi.connectors.core.ConnectorException;
import ru.agimate.controlapi.controller.agent.dto.ToolCallRequest;
import ru.agimate.controlapi.service.channel.handler.dto.ChannelConfig;
import ru.agimate.controlapi.service.channel.handler.dto.OutboundDispatch;
import ru.agimate.controlapi.service.channel.handler.dto.OutboundMessage;
import ru.agimate.controlapi.service.channel.handler.dto.Part;
import ru.agimate.controlapi.service.channel.handler.dto.ToolDefinition;
import ru.agimate.controlapi.service.dto.MessageError;
import ru.agimate.controlapi.service.dto.MessageErrorCodes;
import ru.agimate.controlapi.service.seed.ChannelTexts;
import ru.agimate.controlapi.service.trigger.Trigger;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TelegramChannelHandler")
class TelegramChannelHandlerTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final String IDENTITY = "bot-creds-1";

    @Mock
    private ChannelTexts channelTexts;

    private TelegramChannelHandler handler;
    private ChannelConfig config;

    @BeforeEach
    void setUp() {
        handler = new TelegramChannelHandler("https://app.example.test", channelTexts);
        config = new ChannelConfig(AGENT_ID, "telegram", IDENTITY, Map.of());
    }

    private Trigger trigger(String name, Map<String, Object> data) {
        return Trigger.createBasic("telegram", IDENTITY, name, data);
    }

    @Nested
    @DisplayName("metadata")
    class Metadata {

        @Test
        @DisplayName("exposes all five telegram triggers")
        void triggers() {
            assertEquals(5, handler.listOfTriggers(config).size());
            assertTrue(handler.listOfTriggers(config).stream()
                    .anyMatch(t -> t.triggerName().equals("message_received")));
        }

        @Test
        @DisplayName("declares every tool handleOutput can emit, bound to channel connectionId")
        void tools() {
            List<ToolDefinition> tools = handler.listOfTools(config);
            assertTrue(tools.stream().allMatch(t -> IDENTITY.equals(t.connectionId())));
            assertEquals(
                    List.of("send_message", "send_photo", "send_video", "send_document"),
                    tools.stream().map(ToolDefinition::toolName).toList());
        }

        @Test
        @DisplayName("validateConfig rejects non-telegram connector")
        void validateConfigRejectsWrongConnector() {
            ChannelConfig wrong = new ChannelConfig(AGENT_ID, "slack", IDENTITY, Map.of());
            assertThrows(ConnectorException.class, () -> handler.validateConfig(wrong));
        }

        @Test
        @DisplayName("getConfigFields exposes allowedChatIds as a JSON schema property")
        void configFields() {
            Map<String, Object> schema = handler.getConfigFields();
            assertEquals("object", schema.get("type"));
            @SuppressWarnings("unchecked")
            Map<String, Object> props = (Map<String, Object>) schema.get("properties");
            assertTrue(props.containsKey("allowedChatIds"));
        }
    }

    @Nested
    @DisplayName("handleInput")
    class Convert {

        @Test
        @DisplayName("plain text message")
        void message() {
            String text = handler.handleInput(config,
                    trigger("message_received", Map.of("chatId", 42, "text", "Привет"))).orElseThrow().text();
            assertEquals("Привет", text);
        }

        @Test
        @DisplayName("command keeps the full command line")
        void command() {
            String text = handler.handleInput(config,
                    trigger("command_received", Map.of("chatId", 42, "text", "/start now"))).orElseThrow().text();
            assertEquals("/start now", text);
        }

        @Test
        @DisplayName("callback query is described")
        void callback() {
            String text = handler.handleInput(config,
                    trigger("callback_query", Map.of("chatId", 42, "data", "yes"))).orElseThrow().text();
            assertEquals("[Нажата кнопка] yes", text);
        }

        @Test
        @DisplayName("photo without caption is described, no file fetched")
        void photo() {
            String text = handler.handleInput(config,
                    trigger("photo_received", Map.of("chatId", 42))).orElseThrow().text();
            assertEquals("[Пользователь отправил изображение]", text);
        }

        @Test
        @DisplayName("photo caption is appended")
        void photoWithCaption() {
            String text = handler.handleInput(config,
                    trigger("photo_received", Map.of("chatId", 42, "caption", "смотри"))).orElseThrow().text();
            assertEquals("[Пользователь отправил изображение] смотри", text);
        }

        @Test
        @DisplayName("document uses its file name")
        void document() {
            String text = handler.handleInput(config,
                    trigger("document_received",
                            Map.of("chatId", 42, "document", Map.of("file_name", "report.pdf")))).orElseThrow().text();
            assertEquals("[Пользователь отправил документ: report.pdf]", text);
        }

        @Test
        @DisplayName("материализованное photo (data.parts) → InboundMessage.parts + стаб с caption")
        void photoWithMaterializedParts() {
            var inbound = handler.handleInput(config, trigger("photo_received", Map.of(
                    "chatId", 42,
                    "caption", "смотри",
                    "parts", java.util.List.of(Map.of(
                            "type", "image", "fileId", "agf_1", "mime", "image/jpeg", "size", 8000)))))
                    .orElseThrow();
            assertEquals(1, inbound.parts().size());
            assertEquals("agf_1", inbound.parts().get(0).storageRef());
            assertEquals("image", inbound.parts().get(0).type());
            assertTrue(inbound.text().startsWith("смотри"));
            // Описание файла с id в рамке «уже приложено» (картинка идёт инлайном как Media).
            assertTrue(inbound.text().contains("Описание загруженного файла"));
            assertTrue(inbound.text().contains("agf_1"));
        }
    }

    @Nested
    @DisplayName("replyAddress")
    class ReplyAddress {

        @Test
        @DisplayName("адрес — только chatId входящего сообщения")
        void chatIdOnly() {
            assertEquals(Map.of("chatId", 42), handler.replyAddress(config,
                    trigger("message_received", Map.of("chatId", 42, "text", "hi", "messageId", 7))));
        }

        @Test
        @DisplayName("без chatId адреса нет")
        void noChatNoAddress() {
            assertNull(handler.replyAddress(config, trigger("message_received", Map.of("text", "hi"))));
        }
    }

    @Nested
    @DisplayName("chat filter (allowedChatIds)")
    class ChatFilter {

        @Test
        @DisplayName("allows chats in the list")
        void allowed() {
            ChannelConfig filtered = new ChannelConfig(AGENT_ID, "telegram", IDENTITY, Map.of("allowedChatIds", List.of(42)));
            assertTrue(handler.handleInput(filtered,
                    trigger("message_received", Map.of("chatId", 42, "text", "hi"))).isPresent());
        }

        @Test
        @DisplayName("filters out chats not in the list")
        void filteredOut() {
            ChannelConfig filtered = new ChannelConfig(AGENT_ID, "telegram", IDENTITY, Map.of("allowedChatIds", List.of(42)));
            assertTrue(handler.handleInput(filtered,
                    trigger("message_received", Map.of("chatId", 999, "text", "hi"))).isEmpty());
        }

        @Test
        @DisplayName("empty list means all chats allowed")
        void emptyAllowsAll() {
            assertTrue(handler.handleInput(config,
                    trigger("message_received", Map.of("chatId", 999, "text", "hi"))).isPresent());
        }
    }

    @Nested
    @DisplayName("handleOutput")
    class Process {

        @Test
        @DisplayName("returns send_message tool call with chatId from the reply address")
        void dispatches() {
            OutboundMessage outbound = OutboundMessage.text("Готово");
            OutboundDispatch dispatch = new OutboundDispatch("call-1", null, null, null, null, Map.of("chatId", 42));

            List<ToolCallRequest> requests = handler.handleOutput(config, outbound, dispatch);
            assertEquals(1, requests.size());
            ToolCallRequest r = requests.get(0);

            assertEquals("telegram", r.getConnectorCode());
            assertEquals(IDENTITY, r.getConnectionId());
            assertEquals("send_message", r.getName());
            assertEquals("call-1", r.getId());
            assertEquals("42", r.getInput().get("chatId"));
            assertEquals("Готово", r.getInput().get("text"));
        }

        @Test
        @DisplayName("falls back to config defaultChatId when the reply address has none")
        void defaultChatIdFallback() {
            ChannelConfig withDefault = new ChannelConfig(AGENT_ID, "telegram", IDENTITY, Map.of("defaultChatId", 777));
            OutboundMessage outbound = OutboundMessage.text("Напоминание");
            OutboundDispatch dispatch = new OutboundDispatch("call-2", null, null, null, null, Map.of());

            ToolCallRequest r = handler.handleOutput(withDefault, outbound, dispatch).get(0);

            assertEquals("777", r.getInput().get("chatId"));
        }

        @Test
        @DisplayName("текст + image-part → send_message и send_photo с суффиксом идемпотентности")
        void textWithImagePart() {
            OutboundMessage outbound = new OutboundMessage("Вот скриншот",
                    List.of(new Part("image", "agf_" + UUID.randomUUID(), 1, "image/png", 5, Map.of())));
            OutboundDispatch dispatch = new OutboundDispatch("call-3", null, null, null, null, Map.of("chatId", 42));

            List<ToolCallRequest> requests = handler.handleOutput(config, outbound, dispatch);

            assertEquals(2, requests.size());
            assertEquals("send_message", requests.get(0).getName());
            ToolCallRequest photo = requests.get(1);
            assertEquals("send_photo", photo.getName());
            assertEquals("call-3:" + outbound.parts().get(0).storageRef(), photo.getId());
            assertEquals("42", photo.getInput().get("chatId"));
            assertEquals(outbound.parts().get(0).storageRef(), photo.getInput().get("photo"));
        }

        @Test
        @DisplayName("part без текста: video → send_video, file → send_document")
        void partsOnlyMapping() {
            OutboundMessage outbound = new OutboundMessage("  ", List.of(
                    new Part("video", "agf_" + UUID.randomUUID(), 1, "video/mp4", 5, Map.of()),
                    new Part("file", "agf_" + UUID.randomUUID(), 1, "application/pdf", 5, Map.of())));
            OutboundDispatch dispatch = new OutboundDispatch("call-4", null, null, null, null, Map.of("chatId", 42));

            List<ToolCallRequest> requests = handler.handleOutput(config, outbound, dispatch);

            assertEquals(2, requests.size());
            assertEquals("send_video", requests.get(0).getName());
            assertEquals(outbound.parts().get(0).storageRef(), requests.get(0).getInput().get("video"));
            assertEquals("send_document", requests.get(1).getName());
            assertEquals(outbound.parts().get(1).storageRef(), requests.get(1).getInput().get("document"));
            assertEquals("call-4:" + outbound.parts().get(1).storageRef(), requests.get(1).getId());
        }

        @Test
        @DisplayName("supportsOutboundAttachments = true")
        void supportsAttachments() {
            assertTrue(handler.supportsOutboundAttachments());
        }

        @Test
        @DisplayName("plan.quota_exceeded в error-стриме → inline-кнопка на экран тарифов")
        void quotaErrorGetsPlansButton() throws Exception {
            when(channelTexts.get(ChannelTexts.PLANS_ACTION, "Plans and limits")).thenReturn("Тарифы и лимиты");
            OutboundMessage outbound = new OutboundMessage("Пятичасовой лимит исчерпан.",
                    List.of(), new MessageError(MessageErrorCodes.PLAN_QUOTA_EXCEEDED,
                            Map.of("window", "FIVE_HOURS")));
            OutboundDispatch dispatch = new OutboundDispatch("call-err", "error", null, null, null,
                    Map.of("chatId", 42));

            ToolCallRequest r = handler.handleOutput(config, outbound, dispatch).get(0);

            JsonNode markup = JsonUtils.MAPPER.readTree((String) r.getInput().get("replyMarkup"));
            assertEquals("Тарифы и лимиты", markup.at("/inline_keyboard/0/0/text").asText());
            assertEquals("https://app.example.test/plans", markup.at("/inline_keyboard/0/0/url").asText());
            assertEquals("Пятичасовой лимит исчерпан.", r.getInput().get("text"));
        }

        @Test
        @DisplayName("чужой код или обычный ответ — replyMarkup не добавляется")
        void noButtonForUnknownCodeOrAnswer() {
            OutboundMessage unknown = new OutboundMessage("ошибка", List.of(),
                    new MessageError("llm.call_failed", Map.of()));
            OutboundDispatch errorDispatch = new OutboundDispatch("c1", "error", null, null, null,
                    Map.of("chatId", 42));
            assertNull(handler.handleOutput(config, unknown, errorDispatch).get(0).getInput().get("replyMarkup"));

            OutboundMessage quota = new OutboundMessage("лимит", List.of(),
                    new MessageError(MessageErrorCodes.PLAN_QUOTA_EXCEEDED, Map.of("window", "WEEK")));
            OutboundDispatch answerDispatch = new OutboundDispatch("c2", "answer", null, null, null,
                    Map.of("chatId", 42));
            assertNull(handler.handleOutput(config, quota, answerDispatch).get(0).getInput().get("replyMarkup"));
        }

        @Test
        @DisplayName("throws when chatId is missing and no defaultChatId")
        void missingChatId() {
            OutboundMessage outbound = OutboundMessage.text("Готово");
            OutboundDispatch dispatch = new OutboundDispatch("call-1", null, null, null, null, Map.of());

            assertThrows(ConnectorException.class, () -> handler.handleOutput(config, outbound, dispatch));
        }
    }
}
