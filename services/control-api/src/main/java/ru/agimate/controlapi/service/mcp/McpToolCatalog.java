package ru.agimate.controlapi.service.mcp;

import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import lombok.RequiredArgsConstructor;
import ru.agimate.agentworker.ToolNames;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.connectors.core.ConnectorEnvFactory;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.ToolAvailability;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.enums.DefinitionBinding;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectorRepository;
import ru.agimate.controlapi.service.connection.AgentConnectionAccess;
import ru.agimate.controlapi.service.connection.ConnectionNamespaces;
import ru.agimate.controlapi.service.tool.ToolDefinitionService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What an MCP client sees and what a name it calls means. An agent's tools, addressed by instance:
 * every active binding ({@code agent_connections}) contributes the tools of its connection, minus
 * what ABAC denies — the same rule the agent itself lives under, so a client never gets more than
 * the agent has.
 *
 * <p>It is not {@code AgentService.getAvailableTools}: that one flattens names across connections for
 * an agent that already knows its instances, while a call arriving over MCP carries nothing but a
 * name and has to be routed back to one connection.
 *
 * <p>The catalog is rebuilt per request. Stateless MCP has no session to hang a cache on, and the
 * expensive part (the policy decisions) is already cached inside {@link ConnectionAccessEvaluator}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class McpToolCatalog {

    private final AgentConnectionAccess connectionAccess;
    private final ConnectionRepository connectionRepository;
    private final ConnectorRepository connectorRepository;
    private final ToolDefinitionService toolDefinitionService;
    private final ConnectionAccessEvaluator accessEvaluator;
    private final ConnectorRegistry connectorRegistry;

    /** One tool of one connection, under the name the client sees. */
    public record ToolEntry(UUID connectionId, String connectorCode, String toolName, ConnectorToolSpec spec) {}

    /** {@link ToolAudience#MODEL} for {@code /mcp}, where the client is a model; views list wider. */
    public Map<String, ToolEntry> forAgent(Agent agent, ToolAudience audience) {
        Map<String, ToolEntry> catalog = new LinkedHashMap<>();
        List<Connection> connections = connectionAccess.listUsable(agent.getId());
        if (connections.isEmpty()) {
            return catalog;
        }
        Set<String> boundConnectorCodes = connectionRepository.findActiveBoundConnectorCodes(agent.getId());
        // No definitionBinding means the connector exposes no tools at all (a pure channel) — not an error here.
        Map<String, Connector> connectors = connectorRepository
                .findAllById(connections.stream()
                        .map(Connection::getConnectorCode)
                        .collect(Collectors.toSet()))
                .stream()
                .filter(connector -> connector.getDefinitionBinding() != null)
                .collect(Collectors.toMap(Connector::getCode, Function.identity()));
        List<UUID> dynamicIds = connections.stream()
                .filter(connection -> {
                    Connector connector = connectors.get(connection.getConnectorCode());
                    return connector != null && connector.getDefinitionBinding() == DefinitionBinding.DYNAMIC;
                })
                .map(Connection::getId)
                .toList();
        Map<UUID, Map<String, ConnectorToolSpec>> dynamicTools =
                toolDefinitionService.activeToolsByConnection(dynamicIds);
        for (Connection connection : connections) {
            Connector connector = connectors.get(connection.getConnectorCode());
            if (connector == null) {
                continue;
            }
            addTools(catalog, agent, connection, connector, audience, boundConnectorCodes,
                    dynamicTools.getOrDefault(connection.getId(), Map.of()));
        }
        return catalog;
    }

    private void addTools(Map<String, ToolEntry> catalog, Agent agent, Connection connection, Connector connector,
                          ToolAudience audience, Set<String> boundConnectorCodes,
                          Map<String, ConnectorToolSpec> dynamicTools) {
        Map<String, ConnectorToolSpec> tools = toolDefinitionService.getTools(connection, connector,
                ConnectorEnvFactory.listing(connection.getId()), audience, dynamicTools);
        Map<String, ConnectorToolSpec> visible = new LinkedHashMap<>();
        tools.forEach((toolName, spec) -> {
            if (ToolAvailability.visible(spec, boundConnectorCodes)) {
                visible.put(toolName, spec);
            }
        });
        Map<String, AccessDecision> decisions = accessEvaluator.evaluateAll(
                agent.getId(), connection.getId(), PolicyKind.TOOL, visible.keySet());

        // The same namespace and naming rule the worker uses, so a tool keeps one LLM-facing name
        // across the REST catalog, the run context and MCP. A call is resolved through the catalog,
        // never by taking the name apart.
        String namespace = ConnectionNamespaces.of(connectorRegistry, connection);

        visible.forEach((toolName, spec) -> {
            AccessDecision decision = decisions.get(toolName);
            if (decision == null || !decision.allowed()) {
                return;
            }
            String publicName = ToolNames.llmName(namespace, connection.getConnectorCode(), toolName,
                    catalog.keySet());
            catalog.put(publicName, new ToolEntry(connection.getId(), connection.getConnectorCode(), toolName, spec));
        });
    }
}
