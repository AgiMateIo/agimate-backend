package ru.agimate.agentworker.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import ru.agimate.agentworker.agent.TestTemplates;
import ru.agimate.agentworker.agent.model.AgentChatMessage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Чтение рассуждения из ответа провайдера. Текст живёт на самом сообщении: он и питает 💭-маркер
 * ({@code thinking()} выводится из него), и уезжает обратно провайдеру следующим запросом —
 * {@code OpenAiMessageReasoningSerializationTest} проверяет вторую половину пути.
 *
 * <p>Основной путь — {@link ReasoningPart}, штатная модель Spring AI 2.1. Метаданные
 * {@code reasoningContent} остаются фолбэком на 2.0.x и будут удалены в 2.2; их ключ — приватная
 * константа Spring AI, так что здесь заперта наша половина этого договора.
 */
@DisplayName("LlmMessageMapper — рассуждение из частей ответа, с фолбэком на metadata")
class LlmMessageMapperThinkingTest {

    private static final String CALL_ID = "wf-llm-1";

    private final LlmMessageMapper mapper = new LlmMessageMapper(TestTemplates.of("ru"));

    /** As Spring AI 2.1 builds it: the reasoning rides in a ReasoningPart. */
    private static ChatResponse responseFromParts(String reasoning) {
        AssistantMessage assistant = AssistantMessage.builder()
                .content("готово")
                .reasoning(ReasoningPart.of(reasoning))
                .toolCalls(List.of())
                .build();
        return new ChatResponse(List.of(new Generation(assistant)));
    }

    /** The 2.0.x shape: the reasoning key is always present, empty when absent on the wire. */
    private static ChatResponse response(Map<String, Object> metadata) {
        AssistantMessage assistant = AssistantMessage.builder()
                .content("готово")
                .properties(metadata)
                .toolCalls(List.of())
                .build();
        return new ChatResponse(List.of(new Generation(assistant)));
    }

    private AgentChatMessage turn(ChatResponse response, String callId) {
        StreamAssembler assembler = new StreamAssembler(mapper);
        assembler.accept(response);
        return assembler.message(callId);
    }

    private static Map<String, Object> metadata(String key, Object value) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("finishReason", "stop");
        if (key != null) {
            metadata.put(key, value);
        }
        return metadata;
    }

    @Test
    @DisplayName("ReasoningPart → текст рассуждения на сообщении, thinking = true")
    void reasoningPartKeptOnTheMessage() {
        AgentChatMessage msg = turn(responseFromParts("сначала подумаю"), CALL_ID);

        assertEquals("сначала подумаю", msg.reasoning());
        assertTrue(msg.thinking());
        assertEquals("готово", msg.text());
    }

    @Test
    @DisplayName("пустая ReasoningPart → thinking = false")
    void blankReasoningPartLeavesFlagOff() {
        assertFalse(turn(responseFromParts(""), CALL_ID).thinking());
        assertFalse(turn(responseFromParts("   "), CALL_ID).thinking());
    }

    @Test
    @DisplayName("непустой reasoningContent (2.0.x) → текст рассуждения на сообщении, thinking = true")
    void reasoningContentKeptOnTheMessage() {
        AgentChatMessage msg = turn(response(metadata("reasoningContent", "сначала подумаю")), CALL_ID);

        // Не флаг: этот текст DeepSeek требует обратно в следующем запросе с tools.
        assertEquals("сначала подумаю", msg.reasoning());
        assertTrue(msg.thinking());
        assertEquals("готово", msg.text());
    }

    @Test
    @DisplayName("пустой reasoningContent (модель не рассуждала) → thinking = false")
    void blankReasoningContentLeavesFlagOff() {
        assertFalse(turn(response(metadata("reasoningContent", "")), CALL_ID).thinking());
        assertFalse(turn(response(metadata("reasoningContent", "   ")), CALL_ID).thinking());
    }

    @Test
    @DisplayName("не-строка под ключом не считается рассуждением")
    void nonStringReasoningIgnored() {
        assertFalse(turn(response(metadata("reasoningContent", 42)), CALL_ID).thinking());
    }

    @Test
    @DisplayName("ключа нет вовсе → фолбэк на любой reasoning-ключ (переименование в Spring AI)")
    void fallsBackToAnyReasoningKey() {
        assertTrue(turn(response(metadata("reasoning_content", "подумал")), CALL_ID).thinking());
        assertTrue(turn(response(metadata("reasoning", "подумал")), CALL_ID).thinking());
    }

    @Test
    @DisplayName("метаданных о рассуждении нет — thinking = false, а не исключение")
    void noReasoningMetadataAtAll() {
        assertFalse(turn(response(metadata(null, null)), CALL_ID).thinking());
    }
}
