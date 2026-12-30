package ru.agimate.agentworker.agent;

import ru.agimate.agentworker.agent.model.AgentChatMessage;
import ru.agimate.agentworker.agent.model.ContextMaterial;

import java.util.ArrayList;
import java.util.List;

/**
 * Microcompaction of a run's own context: old tool outputs are the bulk of a long run's growing
 * prompt (each one rides in every later call), and once the model has moved past them they can be
 * replaced with a short placeholder without breaking the tool_use/tool_result pairing. Disclosed
 * material ({@link ContextMaterial#SKILL}/{@link ContextMaterial#TOOLS}) is instructions, not data,
 * and stays whole.
 */
final class ToolResultCompactor {

    /** Valid JSON — the model reads it as the tool result; says what happened and how to get the data back. */
    static final String CLEARED_JSON = "{\"cleared\":\"The tool output was removed to keep the conversation"
            + " within the context budget. Call the tool again if you need this data.\"}";

    private ToolResultCompactor() {
    }

    /**
     * Replaces the contents of tool results in all TOOL messages except the newest
     * {@code keepToolTurns} ones. Returns how many results were cleared.
     */
    static int clearOlder(List<AgentChatMessage> messages, int keepToolTurns) {
        int keep = Math.max(0, keepToolTurns);
        int toolMessages = 0;
        int cleared = 0;
        for (int i = messages.size() - 1; i >= 0; i--) {
            AgentChatMessage message = messages.get(i);
            if (message.role() != AgentChatMessage.Role.TOOL) {
                continue;
            }
            if (toolMessages++ < keep) {
                continue;
            }
            List<AgentChatMessage.ToolResult> updated = new ArrayList<>(message.toolResults().size());
            boolean changed = false;
            for (AgentChatMessage.ToolResult result : message.toolResults()) {
                if (result.material() == ContextMaterial.NONE && shouldClear(result.contentJson())) {
                    updated.add(new AgentChatMessage.ToolResult(result.id(), result.name(),
                            CLEARED_JSON, result.failed(), result.material()));
                    cleared++;
                    changed = true;
                } else {
                    updated.add(result);
                }
            }
            if (changed) {
                messages.set(i, AgentChatMessage.toolResults(updated));
            }
        }
        return cleared;
    }

    /** Only results that actually save tokens: shorter ones and already-cleared ones are left alone. */
    private static boolean shouldClear(String contentJson) {
        return contentJson != null && !CLEARED_JSON.equals(contentJson)
                && contentJson.length() > CLEARED_JSON.length();
    }
}
