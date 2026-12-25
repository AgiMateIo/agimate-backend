package ru.agimate.controlapi.service.tool;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.connectors.core.ConnectorEnvFactory;
import ru.agimate.controlapi.connectors.core.ToolAvailability;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.controller.agent.dto.ToolCallRequest;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.ExecutionKind;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectorRepository;
import ru.agimate.controlapi.service.channel.InputFilterEvaluator;
import ru.agimate.controlapi.service.connection.AgentConnectionAccess;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The single admission gate for a tool call: the connection must be bound to the agent and owned by
 * its user, usable, and carry the connector code the call names; the tool must belong to what that
 * connection exposes to the audience; ABAC, the connector requirement and {@code params_filter}
 * narrow it further. The connector code, the connection and the tool's spec always come from the
 * stored connection, never from the request alone.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ToolCallGate {

    public enum Mode {
        /** The call is about to be executed (worker, channels, MCP, views, agent key). */
        EXECUTE,
        /** The client executes it itself and only asks for the decision (LOOPBACK). */
        LOOPBACK_CHECK
    }

    public record Resolved(Agent agent, Connection connection, Connector connector, AccessDecision decision) {}

    private final AgentConnectionAccess connectionAccess;
    private final ConnectionRepository connectionRepository;
    private final ConnectorRepository connectorRepository;
    private final ToolDefinitionService toolDefinitionService;
    private final ConnectionAccessEvaluator accessEvaluator;

    /** Admission of a new call from a request. */
    public Resolved evaluate(Agent agent, ToolCallRequest request, Mode mode, ToolAudience audience) {
        return resolve(agent, request.getConnectionId(), request.getConnectorCode(), request.getName(),
                request.getInput(), mode, audience);
    }

    /**
     * Admission of an already stored call — for a replay: the authoritative identifiers are the
     * row's own, not the retry's, so a row written before the gate existed (or whose binding or
     * connection has changed since) cannot slip through.
     */
    public Resolved evaluateStored(Agent agent, ToolCallLog log, Mode mode, ToolAudience audience) {
        requireOwnedBy(agent, log);
        return resolve(agent, log.getConnectionId(), log.getConnectorCode(), log.getName(), log.getInput(),
                mode, audience);
    }

    /**
     * A tool result may only be reported for a LOOPBACK call whose connection is the agent user's
     * and whose connector still matches the stored code.
     */
    public void requireLoopbackResult(Agent agent, ToolCallLog log) {
        requireOwnedBy(agent, log);
        UUID connectionId = parseConnectionId(log.getConnectionId());
        Connection connection = connectionRepository
                .findByIdAndUserIdNotDeleted(connectionId, agent.getUserId())
                .orElseThrow(() -> new NotFoundStatusException("Connection not found: " + connectionId));
        if (!Objects.equals(connection.getConnectorCode(), log.getConnectorCode())) {
            throw new ForbiddenStatusException("Tool call does not match its connection");
        }
        Connector connector = connectorRepository.findById(connection.getConnectorCode())
                .orElseThrow(() -> new NotFoundStatusException("Connector not found: " + connection.getConnectorCode()));
        if (connector.getExecutionKind() != ExecutionKind.LOOPBACK) {
            throw new BadRequestStatusException("Only LOOPBACK connectors use /tool/result");
        }
    }

    private Resolved resolve(Agent agent, String rawConnectionId, String requestedConnectorCode,
                             String toolName, Map<String, Object> input, Mode mode, ToolAudience audience) {
        UUID connectionId = parseConnectionId(rawConnectionId);
        Connection connection = connectionAccess.requireAccessible(agent.getId(), connectionId,
                requestedConnectorCode);
        Connector connector = connectorRepository.findById(connection.getConnectorCode())
                .orElseThrow(() -> new NotFoundStatusException("Connector not found: " + connection.getConnectorCode()));
        boolean loopback = connector.getExecutionKind() == ExecutionKind.LOOPBACK;
        if (mode == Mode.EXECUTE && loopback) {
            throw new BadRequestStatusException("Tools of connector '" + connector.getCode()
                    + "' execute on the caller side; use /tool/check and report via /tool/result");
        }
        if (mode == Mode.LOOPBACK_CHECK && !loopback) {
            throw new BadRequestStatusException("Only LOOPBACK connectors use /tool/check");
        }
        ConnectorToolSpec spec = null;
        if (!loopback) {
            Map<String, ConnectorToolSpec> tools = toolDefinitionService.getTools(
                    connection, ConnectorEnvFactory.listing(connection.getId()), audience);
            spec = tools.get(toolName);
            if (spec == null) {
                throw new NotFoundStatusException("Tool '" + toolName + "' is not available for this connection");
            }
        }
        AccessDecision decision = accessEvaluator.evaluate(
                agent.getId(), connection.getId(), PolicyKind.TOOL, toolName);
        if (decision.allowed() && spec != null && spec.requiresConnector() != null
                && !ToolAvailability.allows(spec.requiresConnector(),
                        connectionRepository.findActiveBoundConnectorCodes(agent.getId()))) {
            decision = AccessDecision.deny("Tool '" + toolName + "' requires the '"
                    + spec.requiresConnector() + "' connector, which is not bound to this agent");
        }
        if (decision.allowed() && decision.paramsFilter() != null
                && !InputFilterEvaluator.matches(decision.paramsFilter(), input)) {
            decision = AccessDecision.deny("Tool arguments rejected by params_filter", decision.matchedPolicyId());
        }
        return new Resolved(agent, connection, connector, decision);
    }

    private static void requireOwnedBy(Agent agent, ToolCallLog log) {
        if (!Objects.equals(log.getUserId(), agent.getUserId()) || !Objects.equals(log.getAgentId(), agent.getId())) {
            throw new ForbiddenStatusException("Tool call does not belong to this agent");
        }
    }

    private static UUID parseConnectionId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BadRequestStatusException("connectionId is required");
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            throw new BadRequestStatusException("Invalid connectionId: " + raw);
        }
    }
}
