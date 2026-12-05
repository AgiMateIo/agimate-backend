package ru.agimate.controlapi.service.usage;

import java.util.UUID;

/**
 * The composition of journal {@code call_id}s for charges that are not LLM calls. The prefixes are
 * constants because the reconciliation job matches on them, and a duplicated literal would drift.
 */
public final class UsageCallIds {

    public static final String TOOL_PREFIX = "tool:";
    public static final String MEDIA_PREFIX = "media:";

    private UsageCallIds() {
    }

    public static String tool(UUID toolCallId) {
        return TOOL_PREFIX + toolCallId;
    }

    /** Fallback key for a media call that carries no tool call id of its own. */
    public static String media(UUID callId) {
        return MEDIA_PREFIX + callId;
    }
}
