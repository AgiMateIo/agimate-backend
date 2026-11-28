package ru.agimate.controlapi.connectors.core;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;

import java.util.HashMap;
import java.util.Map;

/**
 * Static map «connector code + tool name → connector the tool requires», built from the handlers'
 * declared specs. The execution boundary has no {@link ConnectorToolSpec} in hand, only the call's
 * names, and the specs are constant per connector — so the requirement is resolved without a lookup
 * into a connection or a database row.
 */
@Component
public class ToolRequirements {

    private final ConnectorRegistry registry;
    private volatile Map<String, Map<String, String>> requirements;

    @Autowired
    public ToolRequirements(ConnectorRegistry registry) {
        this.registry = registry;
    }

    /** An explicit map — for tests. */
    ToolRequirements(Map<String, Map<String, String>> requirements) {
        this.registry = null;
        this.requirements = requirements;
    }

    /** The connector the tool requires, or {@code null} when it requires none (or is unknown). */
    public String requiredConnector(String connectorCode, String toolName) {
        if (connectorCode == null || toolName == null) {
            return null;
        }
        return requirements().getOrDefault(connectorCode, Map.of()).get(toolName);
    }

    private Map<String, Map<String, String>> requirements() {
        Map<String, Map<String, String>> local = requirements;
        if (local == null) {
            synchronized (this) {
                local = requirements;
                if (local == null) {
                    local = build();
                    requirements = local;
                }
            }
        }
        return local;
    }

    private Map<String, Map<String, String>> build() {
        Map<String, Map<String, String>> result = new HashMap<>();
        for (ConnectorHandler handler : registry.getHandlers()) {
            if (!(handler instanceof ToolProvider provider)) {
                continue;
            }
            Map<String, String> required = new HashMap<>();
            for (Map.Entry<String, ConnectorToolSpec> tool : provider.getTools().entrySet()) {
                if (tool.getValue().requiresConnector() != null) {
                    required.put(tool.getKey(), tool.getValue().requiresConnector());
                }
            }
            if (!required.isEmpty()) {
                result.put(handler.connectorCode(), Map.copyOf(required));
            }
        }
        return Map.copyOf(result);
    }
}
