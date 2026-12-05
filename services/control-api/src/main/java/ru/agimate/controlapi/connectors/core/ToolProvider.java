package ru.agimate.controlapi.connectors.core;

import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;

import java.util.Map;

/**
 * A connector capability: the tools available to the LLM. Implemented by the facade (usually through
 * {@link BaseConnectorHandler}, which builds the specs by reflection over the tool service's
 * {@code @Tool} methods); dynamic connectors (MCP) implement it directly.
 */
public interface ToolProvider {

    Map<String, ConnectorToolSpec> getTools();

    /**
     * Tool specs for one particular connector instance. By default they equal the static
     * {@link #getTools()} — most connectors do not depend on the instance. A STATIC connector whose set
     * still varies per instance overrides it (the IDE connector). DYNAMIC connectors (MCP) do not: their
     * cached {@code connection_tools} are read by {@code ToolDefinitionService} itself. The context
     * carries connectionId; listing needs no decrypted credentials.
     */
    default Map<String, ConnectorToolSpec> getTools(ConnectorEnv env) {
        return getTools();
    }

    /**
     * Whether the tools only work inside the live session of their own prompt channel (the IDE
     * connector: fs/terminal live in the ACP connection). {@code true} → a run whose prompt channel
     * is a different one gets no such tools, even when a skill declares the connector as required:
     * outside the session every call fails, and the schemas would only be burning context. Listings
     * ({@code ToolDefinitionService}) are unaffected — the catalogue and the ABAC policy editor must
     * see the tools regardless of any session.
     */
    default boolean sessionScopedTools() {
        return false;
    }

    Map<String, Object> executeTool(ConnectorEnv env, String toolName, Map<String, Object> args);

    /**
     * Whether the call may be replayed after a crash. The default is reversible: a tool is repeated
     * only when it is safe to repeat. A connector whose tool has an irreversible side effect declares
     * it {@link ToolExecutionPolicy#nonReplayable} with the budget for the whole attempt.
     *
     * <p>Pure by contract: it runs before the dispatch claim and must not touch the connection,
     * credentials or the network — choosing the policy must never be a side effect of the call.
     */
    default ToolExecutionPolicy executionPolicy(String toolName, Map<String, Object> input) {
        return ToolExecutionPolicy.replayable();
    }

    /**
     * Who pays for a call of {@code toolName} — the axis the central usage gate keys on. The default
     * {@link ToolUsageMode#FREE} keeps every existing connector ungated; a connector whose calls cost
     * the platform money overrides it.
     */
    default ToolUsageMode usageMode(String toolName) {
        return ToolUsageMode.FREE;
    }
}
