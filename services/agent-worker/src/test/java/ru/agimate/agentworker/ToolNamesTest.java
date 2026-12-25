package ru.agimate.agentworker;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolNamesTest {

    @Test
    @DisplayName("internal: connector code + __ + name")
    void internalName() {
        assertEquals("time__schedule", ToolNames.llmName("time", "time", "schedule", Set.of()));
    }

    @Test
    @DisplayName("external: full_code + __ + name")
    void externalName() {
        assertEquals("mcp_context7__get_tasks", ToolNames.llmName("mcp_context7", "mcp", "get_tasks", Set.of()));
    }

    @Test
    @DisplayName("пустой или отсутствующий namespace заменяется кодом коннектора")
    void blankNamespaceFallsBackToConnectorCode() {
        assertEquals("time__schedule", ToolNames.llmName("", "time", "schedule", Set.of()));
        assertEquals("time__schedule", ToolNames.llmName(null, "time", "schedule", Set.of()));
    }

    @Test
    @DisplayName("небезопасные символы внутри компонента санитизируются, дефис сохраняется")
    void sanitizesComponents() {
        assertEquals("mcp_context7__get_docs", ToolNames.llmName("mcp_context7", "mcp", "get.docs", Set.of()));
        assertEquals("ns__a_b_c", ToolNames.llmName("ns", "ns", "a b/c", Set.of()));
        assertEquals("ns_____", ToolNames.llmName("ns", "ns", "имя", Set.of()));
        assertEquals("persist-memory__get_memory",
                ToolNames.llmName("persist-memory", "persist-memory", "get_memory", Set.of()));
    }

    @Test
    @DisplayName("длинное имя урезается до 64 символов с детерминированным hash-хвостом")
    void longNameIsCapped() {
        String name = ToolNames.llmName("ns", "ns", "a".repeat(80), Set.of());
        String again = ToolNames.llmName("ns", "ns", "a".repeat(80), Set.of());
        String other = ToolNames.llmName("ns", "ns", "a".repeat(79) + "b", Set.of());

        assertTrue(name.length() <= 64);
        assertTrue(name.length() > 3);
        assertEquals(name, again);
        assertTrue(!name.equals(other));
    }

    @Test
    @DisplayName("занятое имя получает первый свободный числовой суффикс")
    void collisionGetsSuffix() {
        assertEquals("time__schedule", ToolNames.llmName("time", "time", "schedule", Set.of()));
        assertEquals("time__schedule_2",
                ToolNames.llmName("time", "time", "schedule", Set.of("time__schedule")));
        assertEquals("time__schedule_3",
                ToolNames.llmName("time", "time", "schedule", Set.of("time__schedule", "time__schedule_2")));
    }

    @Test
    @DisplayName("суффикс длинного имени тоже укладывается в 64 символа")
    void suffixedLongNameIsCapped() {
        String base = ToolNames.llmName("ns", "ns", "a".repeat(80), Set.of());
        String suffixed = ToolNames.llmName("ns", "ns", "a".repeat(80), Set.of(base));

        assertTrue(suffixed.length() <= 64);
        assertTrue(!suffixed.equals(base));
    }

    @Test
    @DisplayName("уникальность подписи: занятый ярлык получает первый свободный суффикс")
    void uniqueLabel() {
        assertEquals("x", ToolNames.unique(Set.of(), "x"));
        assertEquals("x_2", ToolNames.unique(Set.of("x"), "x"));
        assertEquals("x_3", ToolNames.unique(Set.of("x", "x_2"), "x"));
    }
}
