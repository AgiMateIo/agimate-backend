package ru.agimate.controlapi.controller.manage.dto.session;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.service.dto.MessageError;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The row goes to the frontend as-is, so the field names — and which nulls stay keys — are the contract. */
@DisplayName("SessionMessageResponse — toolCalls на проводе")
class SessionMessageResponseJsonTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    @DisplayName("строка без вызовов несёт toolCalls: null ключом, а не пропускает поле")
    void nullToolCallsStaysAKey() {
        String json = mapper.writeValueAsString(new SessionMessageResponse(
                null, null, "USER", null, "привет", null, null, null, null, null));

        assertEquals("{\"id\":null,\"messageId\":null,\"direction\":\"USER\",\"stream\":null,"
                + "\"text\":\"привет\",\"parts\":null,\"toolCallIds\":null,\"toolCalls\":null,"
                + "\"error\":null,\"createdAt\":null}", json);
    }

    @Test
    @DisplayName("viewUri: null выводится ключом — «вью нет» и «не резолвили» остаются различимы")
    void viewUriNullStaysAKey() {
        String json = mapper.writeValueAsString(new SessionMessageResponse(
                null, null, "AGENT", "progress", "🔧 get_memory", null, List.of("c1"),
                List.of(new ToolCallDescriptor("c1", "get_memory", "conn-1", null)),
                null, null));

        assertEquals("{\"id\":null,\"messageId\":null,\"direction\":\"AGENT\",\"stream\":\"progress\","
                + "\"text\":\"🔧 get_memory\",\"parts\":null,\"toolCallIds\":[\"c1\"],"
                + "\"toolCalls\":[{\"toolCallId\":\"c1\",\"name\":\"get_memory\","
                + "\"connectionId\":\"conn-1\",\"viewUri\":null}],\"error\":null,\"createdAt\":null}", json);
    }

    @Test
    @DisplayName("дескриптор ошибки выводится в JSON строкой error")
    void errorIsSerialized() {
        String json = mapper.writeValueAsString(new SessionMessageResponse(
                null, null, "AGENT", "error", "лимит исчерпан", null, null, null,
                new MessageError("plan.quota_exceeded", Map.of("window", "FIVE_HOURS")), null));

        assertEquals("{\"id\":null,\"messageId\":null,\"direction\":\"AGENT\",\"stream\":\"error\","
                + "\"text\":\"лимит исчерпан\",\"parts\":null,\"toolCallIds\":null,\"toolCalls\":null,"
                + "\"error\":{\"code\":\"plan.quota_exceeded\",\"params\":{\"window\":\"FIVE_HOURS\"}},"
                + "\"createdAt\":null}", json);
    }
}
