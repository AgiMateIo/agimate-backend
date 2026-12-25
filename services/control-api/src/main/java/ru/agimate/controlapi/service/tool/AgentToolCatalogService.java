package ru.agimate.controlapi.service.tool;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.agentworker.ToolNames;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.connectors.core.ConnectorEnvFactory;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.InternalConnectorHandler;
import ru.agimate.controlapi.connectors.core.ToolAvailability;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.controller.agent.dto.AgentToolResponse;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.enums.DefinitionBinding;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.AgentConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectorRepository;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What an external agent may see and call: the active bindings ({@code agent_connections}) whose
 * connection is usable, minus what ABAC denies and what the tool's connector requirement hides —
 * the same rule {@code McpToolCatalog} applies, in the REST shape. An unbound connection is never
 * listed and never resolved, even when it belongs to the same user.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgentToolCatalogService {

    private final AgentConnectionRepository agentConnectionRepository;
    private final ConnectionRepository connectionRepository;
    private final ConnectorRepository connectorRepository;
    private final ToolDefinitionService toolDefinitionService;
    private final ConnectionAccessEvaluator accessEvaluator;
    private final ConnectorRegistry connectorRegistry;

    /** Every tool of every bound usable connection, addressed by connection. */
    public List<AgentToolResponse> availableTools(UUID agentId) {
        List<AgentConnection> bindings = agentConnectionRepository.findActiveByAgentId(agentId);
        if (bindings.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = bindings.stream().map(AgentConnection::getConnectionId).toList();
        Map<UUID, Connection> connections = connectionRepository.findByIdInNotDeleted(ids).stream()
                .filter(Connection::isUsable)
                .collect(Collectors.toMap(Connection::getId, Function.identity()));
        if (connections.isEmpty()) {
            return List.of();
        }
        Set<String> boundConnectorCodes = connectionRepository.findActiveBoundConnectorCodes(agentId);
        Set<String> takenDisplayNames = new HashSet<>();
        List<AgentToolResponse> result = new ArrayList<>();
        for (AgentConnection binding : bindings) {
            Connection connection = connections.get(binding.getConnectionId());
            if (connection == null) {
                continue;
            }
            Map<String, ConnectorToolSpec> tools = allowedTools(agentId, connection, boundConnectorCodes);
            String namespace = namespaceOf(connection);
            tools.forEach((name, spec) -> {
                String displayName = ToolNames.unique(takenDisplayNames,
                        namespace.isBlank() ? name : namespace + "." + name);
                takenDisplayNames.add(displayName);
                result.add(new AgentToolResponse(
                        connection.getId(),
                        connection.getConnectorCode(),
                        connection.getFullCode(),
                        name,
                        displayName,
                        spec.description(),
                        paramsOf(spec.inputSchema()),
                        spec.inputSchema()));
            });
        }
        return result;
    }

    /**
     * Tools of one connector for the agent. With {@code connectionId} — that bound, usable connection;
     * without it a STATIC connector resolves its single bound usable connection; DYNAMIC needs an
     * instance. Never resolves a connection the agent is not bound to.
     */
    public Map<String, ConnectorToolSpec> toolsForConnector(UUID agentId, UUID userId, String connectorCode,
                                                            UUID connectionId) {
        Connector connector = connectorRepository.findById(connectorCode)
                .orElseThrow(() -> new NotFoundStatusException("Connector not found: " + connectorCode));
        if (connector.getDefinitionBinding() == null) {
            throw new BadRequestStatusException("Connector does not expose tool definitions: " + connectorCode);
        }
        Connection connection = connectionId != null
                ? boundConnection(agentId, userId, connectorCode, connectionId)
                : singleBoundConnection(connector, agentId, connectorCode);
        Set<String> boundConnectorCodes = connectionRepository.findActiveBoundConnectorCodes(agentId);
        return allowedTools(agentId, connection, boundConnectorCodes);
    }

    private Connection boundConnection(UUID agentId, UUID userId, String connectorCode, UUID connectionId) {
        Connection connection = connectionRepository.findByIdAndUserIdNotDeleted(connectionId, userId)
                .orElseThrow(() -> new NotFoundStatusException("Connection not found: " + connectionId));
        if (!connectorCode.equals(connection.getConnectorCode())) {
            throw new BadRequestStatusException("Connection belongs to connector '" + connection.getConnectorCode()
                    + "', not '" + connectorCode + "'");
        }
        if (agentConnectionRepository.findActiveBinding(agentId, connectionId).isEmpty()) {
            throw new NotFoundStatusException("Connection not found: " + connectionId);
        }
        requireUsable(connection);
        return connection;
    }

    private Connection singleBoundConnection(Connector connector, UUID agentId, String connectorCode) {
        if (connector.getDefinitionBinding() == DefinitionBinding.DYNAMIC) {
            throw new BadRequestStatusException("This connector requires an instance connectionId (connectionId)");
        }
        List<Connection> bound = connectionRepository.findActiveBoundToAgent(agentId).stream()
                .filter(Connection::isUsable)
                .filter(candidate -> connectorCode.equals(candidate.getConnectorCode()))
                .toList();
        if (bound.isEmpty()) {
            throw new NotFoundStatusException("Connection not found: no bound connection of connector '"
                    + connectorCode + "'");
        }
        if (bound.size() > 1) {
            throw new BadRequestStatusException("Several connections of connector '" + connectorCode
                    + "' are bound to the agent; pass connectionId");
        }
        return bound.get(0);
    }

    private static void requireUsable(Connection connection) {
        if (!connection.isUsable()) {
            throw new ForbiddenStatusException("Connection is not available: disabled or not authorized");
        }
    }

    private Map<String, ConnectorToolSpec> allowedTools(UUID agentId, Connection connection,
                                                        Set<String> boundConnectorCodes) {
        Map<String, ConnectorToolSpec> tools = toolDefinitionService.getTools(
                connection, ConnectorEnvFactory.listing(connection.getId()), ToolAudience.MODEL);
        Map<String, ConnectorToolSpec> visible = new LinkedHashMap<>();
        tools.forEach((name, spec) -> {
            if (ToolAvailability.visible(spec, boundConnectorCodes)) {
                visible.put(name, spec);
            }
        });
        Map<String, AccessDecision> decisions = accessEvaluator.evaluateAll(
                agentId, connection.getId(), PolicyKind.TOOL, visible.keySet());
        Map<String, ConnectorToolSpec> allowed = new LinkedHashMap<>();
        visible.forEach((name, spec) -> {
            AccessDecision decision = decisions.get(name);
            if (decision != null && decision.allowed()) {
                allowed.put(name, spec);
            }
        });
        return allowed;
    }

    /** Same namespace as the worker's LLM-facing tool name: internal → connector code, external → full code. */
    private String namespaceOf(Connection connection) {
        boolean internal = connectorRegistry.findHandler(connection.getConnectorCode())
                .map(InternalConnectorHandler.class::isInstance)
                .orElse(false);
        String namespace = internal ? connection.getConnectorCode() : connection.getFullCode();
        return namespace == null ? "" : namespace;
    }

    private static List<String> paramsOf(JsonSchema schema) {
        if (schema == null || schema.properties() == null) {
            return List.of();
        }
        return List.copyOf(schema.properties().keySet());
    }
}
