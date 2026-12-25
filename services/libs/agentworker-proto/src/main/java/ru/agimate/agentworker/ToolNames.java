package ru.agimate.agentworker;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * The one rule for a tool's LLM-facing name, shared by control-api (which computes
 * {@code ConnectorToolSpec.llm_name}) and the worker (which falls back to it against an older
 * control-api). The same name must stand in the run's tool listing, in {@code load_tools}
 * arguments, in the MCP catalog and in the agent REST catalog — a one-character drift between
 * any two of them would break the history match and leave an agent unable to address its tools.
 */
public final class ToolNames {

    private static final Pattern UNSAFE_NAME_CHAR = Pattern.compile("[^A-Za-z0-9_-]");
    private static final int MAX_NAME_LENGTH = 64;

    private ToolNames() {
    }

    /**
     * The LLM-facing name: {@code {namespace}__{name}} over {@code [A-Za-z0-9_-]}, at most 64
     * characters. A blank namespace falls back to the connector code; dots and other unsafe
     * characters inside a component become {@code _} (components are joined by exactly two
     * underscores). A long name keeps a deterministic hash tail; a collision against
     * {@code taken} gets a numeric suffix — the later duplicate, walk order preserved.
     */
    public static String llmName(String namespace, String connectorCode, String name, Set<String> taken) {
        String ns = namespace == null || namespace.isBlank() ? connectorCode : namespace;
        String base = component(ns) + "__" + component(name);
        String candidate = cap(base);
        int n = 2;
        while (taken.contains(candidate)) {
            candidate = cap(base + "_" + n);
            n++;
        }
        return candidate;
    }

    /**
     * Make a human-readable qualified label unique: the later duplicate gets a numeric suffix —
     * deterministic as long as both sides walk the labels in the same order.
     */
    public static String unique(Set<String> taken, String label) {
        if (!taken.contains(label)) {
            return label;
        }
        int n = 2;
        while (taken.contains(label + "_" + n)) {
            n++;
        }
        return label + "_" + n;
    }

    private static String component(String value) {
        return UNSAFE_NAME_CHAR.matcher(value == null ? "" : value).replaceAll("_");
    }

    private static String cap(String name) {
        if (name.length() <= MAX_NAME_LENGTH) {
            return name;
        }
        String tail = Integer.toHexString(name.hashCode());
        return name.substring(0, MAX_NAME_LENGTH - tail.length() - 1) + "_" + tail;
    }
}
