package ru.agimate.controlapi.service.tool;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.agentworker.ToolNames;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.connectors.core.ConnectorEnvFactory;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.ToolAvailability;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.controller.agent.dto.AgentToolResponse;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.enums.DefinitionBinding;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectorRepository;
import ru.agimate.controlapi.service.connection.AgentConnectionAccess;
import ru.agimate.controlapi.service.connection.ConnectionNamespaces;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What an external agent may see: the active bindings to usable connections of the agent's user,
 * minus what ABAC denies and what the tool's connector requirement hides — the same rule
 * {@code McpToolCatalog} applies, in the REST shape. The access gate lives in
 * {@link AgentConnectionAccess}; this service adds visibility and ABAC.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgentToolCatalogService {

    private final ConnectionRepository connectionRepository;
    private final ConnectorRepository connectorRepository;
    private final ToolDefinitionService toolDefinitionService;
    private final ConnectionAccessEvaluator accessEvaluator;
    private final ConnectorRegistry connectorRegistry;
    private final AgentConnectionAccess connectionAccess;

    /** Every tool of every bound usable connection, addressed by connection. */
    public List<AgentToolResponse> availableTools(UUID agentId) {
        List<Connection> connections = connectionAccess.listUsable(agentId);
        if (connections.isEmpty()) {
            return List.of();
        }
        Set<String> boundConnectorCodes = connectionRepository.findActiveBoundConnectorCodes(agentId);
        Set<String> takenLlmNames = new HashSet<>();
        List<AgentToolResponse> result = new ArrayList<>();
        for (Connection connection : connections) {
            Map<String, ConnectorToolSpec> tools = allowedTools(agentId, connection, boundConnectorCodes);
            String namespace = ConnectionNamespaces.of(connectorRegistry, connection);
            tools.forEach((name, spec) -> {
                String llmName = ToolNames.llmName(namespace, connection.getConnectorCode(), name, takenLlmNames);
                takenLlmNames.add(llmName);
                result.add(new AgentToolResponse(
                        connection.getId(),
                        connection.getConnectorCode(),
                        connection.getFullCode(),
                        name,
                        llmName,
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
    public Map<String, ConnectorToolSpec> toolsForConnector(UUID agentId, String connectorCode, UUID connectionId) {
        Connector connector = connectorRepository.findById(connectorCode)
                .orElseThrow(() -> new NotFoundStatusException("Connector not found: " + connectorCode));
        if (connector.getDefinitionBinding() == null) {
            throw new BadRequestStatusException("Connector does not expose tool definitions: " + connectorCode);
        }
        Connection connection = connectionId != null
                ? connectionAccess.requireAccessible(agentId, connectionId, connectorCode)
                : singleBoundConnection(connector, agentId, connectorCode);
        Set<String> boundConnectorCodes = connectionRepository.findActiveBoundConnectorCodes(agentId);
        return allowedTools(agentId, connection, boundConnectorCodes);
    }

    private Connection singleBoundConnection(Connector connector, UUID agentId, String connectorCode) {
        if (connector.getDefinitionBinding() == DefinitionBinding.DYNAMIC) {
            throw new BadRequestStatusException("This connector requires an instance connectionId (connectionId)");
        }
        List<Connection> bound = connectionAccess.listUsable(agentId).stream()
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

    private static List<String> paramsOf(JsonSchema schema) {
        if (schema == null || schema.properties() == null) {
            return List.of();
        }
        return List.copyOf(schema.properties().keySet());
    }
}
