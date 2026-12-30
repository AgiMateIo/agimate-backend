package ru.agimate.agentworker.agent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.agentworker.agent.model.AgentChatMessage;
import ru.agimate.agentworker.agent.model.ContextMaterial;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ToolResultCompactorTest {

    private static final String BIG = "{\"data\":\"" + "x".repeat(500) + "\"}";

    private static AgentChatMessage tool(AgentChatMessage.ToolResult... results) {
        return AgentChatMessage.toolResults(List.of(results));
    }

    private static AgentChatMessage.ToolResult result(String id, ContextMaterial material) {
        return new AgentChatMessage.ToolResult(id, "tool", BIG, false, material);
    }

    @Test
    @DisplayName("очищает старые TOOL-ходы, последние keep остаются дословными")
    void clearsOlderToolTurns() {
        List<AgentChatMessage> messages = new ArrayList<>(List.of(
                AgentChatMessage.user("hi"),
                tool(result("old", ContextMaterial.NONE)),
                tool(result("kept", ContextMaterial.NONE))));

        assertEquals(1, ToolResultCompactor.clearOlder(messages, 1));

        assertEquals(ToolResultCompactor.CLEARED_JSON,
                messages.get(1).toolResults().get(0).contentJson());
        assertEquals(BIG, messages.get(2).toolResults().get(0).contentJson());
    }

    @Test
    @DisplayName("раскрытые навыки и инструменты (SKILL/TOOLS) не очищаются")
    void keepsDisclosedMaterial() {
        List<AgentChatMessage> messages = new ArrayList<>(List.of(
                tool(result("skill", ContextMaterial.SKILL)),
                tool(result("tools", ContextMaterial.TOOLS)),
                tool(result("old", ContextMaterial.NONE)),
                tool(result("kept", ContextMaterial.NONE))));

        assertEquals(1, ToolResultCompactor.clearOlder(messages, 1));

        assertEquals(BIG, messages.get(0).toolResults().get(0).contentJson());
        assertEquals(BIG, messages.get(1).toolResults().get(0).contentJson());
        assertEquals(ToolResultCompactor.CLEARED_JSON,
                messages.get(2).toolResults().get(0).contentJson());
        assertEquals(BIG, messages.get(3).toolResults().get(0).contentJson());
    }

    @Test
    @DisplayName("пустой список и нулевой keep ничего не теряют и не падают")
    void handlesEmptyAndZeroKeep() {
        List<AgentChatMessage> empty = new ArrayList<>();
        assertEquals(0, ToolResultCompactor.clearOlder(empty, 2));

        List<AgentChatMessage> one = new ArrayList<>(List.of(tool(result("a", ContextMaterial.NONE))));
        assertEquals(1, ToolResultCompactor.clearOlder(one, 0));
    }

    @Test
    @DisplayName("отрицательный keep читается как ноль; id, имя и failed сохраняются")
    void negativeKeepClearsAllAndPreservesShape() {
        AgentChatMessage.ToolResult failed = new AgentChatMessage.ToolResult("c1", "search", BIG, true);
        List<AgentChatMessage> messages = new ArrayList<>(List.of(tool(failed)));

        assertEquals(1, ToolResultCompactor.clearOlder(messages, -5));

        AgentChatMessage.ToolResult cleared = messages.get(0).toolResults().get(0);
        assertEquals("c1", cleared.id());
        assertEquals("search", cleared.name());
        assertEquals(true, cleared.failed());
        assertEquals(ToolResultCompactor.CLEARED_JSON, cleared.contentJson());
    }

    @Test
    @DisplayName("в одном TOOL-ходе чистится только обычный результат, SKILL остаётся")
    void clearsOnlyPlainResultsInMixedMessage() {
        List<AgentChatMessage> messages = new ArrayList<>(List.of(
                tool(result("skill", ContextMaterial.SKILL), result("plain", ContextMaterial.NONE))));

        assertEquals(1, ToolResultCompactor.clearOlder(messages, 0));

        assertEquals(BIG, messages.get(0).toolResults().get(0).contentJson());
        assertEquals(ToolResultCompactor.CLEARED_JSON,
                messages.get(0).toolResults().get(1).contentJson());
    }

    @Test
    @DisplayName("повторная зачистка идемпотентна")
    void isIdempotent() {
        List<AgentChatMessage> messages = new ArrayList<>(List.of(tool(result("a", ContextMaterial.NONE))));

        assertEquals(1, ToolResultCompactor.clearOlder(messages, 0));
        assertEquals(0, ToolResultCompactor.clearOlder(messages, 0));
        assertEquals(ToolResultCompactor.CLEARED_JSON, messages.get(0).toolResults().get(0).contentJson());
    }
}
