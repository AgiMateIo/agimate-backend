package ru.agimate.controlapi.connectors.core;

import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;

import java.util.Set;

/**
 * The one predicate behind {@code @Tool(requiresConnector)}: a tool is available only while the agent
 * has the named connector bound. Used both to hide tools from the agent-facing catalogues and to refuse
 * a call by name — one rule, so a surface cannot answer differently from another.
 */
public final class ToolAvailability {

    private ToolAvailability() {
    }

    public static boolean allows(String requiredConnector, Set<String> boundConnectorCodes) {
        return requiredConnector == null || boundConnectorCodes.contains(requiredConnector);
    }

    public static boolean visible(ConnectorToolSpec spec, Set<String> boundConnectorCodes) {
        return allows(spec.requiresConnector(), boundConnectorCodes);
    }
}
