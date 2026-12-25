package ru.agimate.controlapi.service.connection;

import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.InternalConnectorHandler;
import ru.agimate.controlapi.database.entities.Connection;

/**
 * The one place that answers «which namespace does this connection contribute to tool names»:
 * internal mode rows are named by their connector code, external instances by {@code full_code}.
 * Used by the worker catalog, the MCP catalog and the agent REST catalog alike.
 */
public final class ConnectionNamespaces {

    private ConnectionNamespaces() {
    }

    public static String of(ConnectorRegistry registry, Connection connection) {
        boolean internal = registry.findHandler(connection.getConnectorCode())
                .map(InternalConnectorHandler.class::isInstance)
                .orElse(false);
        String namespace = internal ? connection.getConnectorCode() : connection.getFullCode();
        if (namespace == null || namespace.isBlank()) {
            return connection.getConnectorCode() == null ? "" : connection.getConnectorCode();
        }
        return namespace;
    }
}
