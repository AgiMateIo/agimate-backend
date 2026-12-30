package ru.agimate.controlapi.service.session.compaction;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.entities.AgentRunTurn;
import ru.agimate.controlapi.database.enums.AgentTurnRole;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("SessionTranscript — разговор текстом для пересказа")
class SessionTranscriptTest {

    private static AgentRunTurn turn(AgentTurnRole role, String text) {
        return AgentRunTurn.builder().role(role).text(text).build();
    }

    @Test
    @DisplayName("реплики, вызов тула и результат — строками; старая сводка не повторяется")
    void rendersARun() {
        AgentRunTurn call = turn(AgentTurnRole.ASSISTANT, "смотрю");
        call.setToolCalls(List.of(Map.of("id", "c1", "name", "board.get_tasks", "argumentsJson", "{\"s\":1}")));
        AgentRunTurn result = turn(AgentTurnRole.TOOL, null);
        result.setToolResults(List.of(Map.of("id", "c1", "name", "board.get_tasks", "outputJson", "[]", "failed", false)));

        String text = SessionTranscript.renderRun(List.of(
                turn(AgentTurnRole.SYSTEM, "прежняя сводка"),
                turn(AgentTurnRole.USER, "что на доске?"),
                call, result,
                turn(AgentTurnRole.ASSISTANT, "пусто")));

        assertEquals("""
                User: что на доске?
                Agent: смотрю
                Agent called: board.get_tasks {"s":1}
                Tool result: board.get_tasks → []
                Agent: пусто""", text);
    }

    @Test
    @DisplayName("бюджет кончился — теряются старые раны, а не свежие, и это видно")
    void dropsOldestFirst() {
        List<List<AgentRunTurn>> runs = List.of(
                List.of(turn(AgentTurnRole.USER, "старое " + "x".repeat(100))),
                List.of(turn(AgentTurnRole.USER, "свежее")));

        String text = SessionTranscript.render(runs, 50);

        assertTrue(text.startsWith(SessionTranscript.OMITTED), text);
        assertTrue(text.endsWith("User: свежее"), text);
        assertFalse(text.contains("старое"), text);
    }

    @Test
    @DisplayName("самый свежий ран больше бюджета — берём хвост, а не блок целиком")
    void capsTheNewestBlockToo() {
        List<List<AgentRunTurn>> runs = List.of(List.of(
                turn(AgentTurnRole.USER, "x".repeat(300)),
                turn(AgentTurnRole.ASSISTANT, "финал")));

        String text = SessionTranscript.render(runs, 80);

        assertTrue(text.length() <= 80, () -> "бюджет превышен: " + text.length());
        assertTrue(text.startsWith(SessionTranscript.OMITTED), text);
        assertTrue(text.endsWith("Agent: финал"), text);
        assertFalse(text.contains("x"), "хвост должен начинаться с целой строки, а не с обрывка: " + text);
    }

    @Test
    @DisplayName("бюджет меньше маркера: результат всё равно не превышает бюджет")
    void tinyBudgetStaysWithinCap() {
        String text = SessionTranscript.render(
                List.of(List.of(turn(AgentTurnRole.USER, "x".repeat(200)))), 10);

        assertTrue(text.length() <= 10, () -> "бюджет превышен: " + text.length());
    }
}
