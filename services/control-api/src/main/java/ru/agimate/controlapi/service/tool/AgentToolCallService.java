package ru.agimate.controlapi.service.tool;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.common.util.JsonUtils;
import ru.agimate.common.util.UUIDUtils;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.AccessEffect;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.connectors.core.ToolAvailability;
import ru.agimate.controlapi.connectors.core.ToolRequirements;
import ru.agimate.controlapi.connectors.core.execution.ToolExecutionService;
import ru.agimate.controlapi.controller.agent.dto.ToolCallRequest;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.enums.ToolCallInitiator;
import ru.agimate.controlapi.database.repositories.AgentConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.service.AgentService;
import ru.agimate.controlapi.service.ConnectorService;
import ru.agimate.controlapi.service.channel.InputFilterEvaluator;
import ru.agimate.controlapi.service.dto.IToolResult;
import ru.agimate.controlapi.service.dto.ToolResult;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AgentToolCallService {

    private final AgentService agentService;
    private final ToolCallLogService toolCallLogService;
    private final ConnectionAccessEvaluator accessEvaluator;
    private final ConnectorService connectorService;
    private final ToolExecutionService toolExecutionService;
    private final ToolRequirements toolRequirements;
    private final ConnectionRepository connectionRepository;
    private final AgentConnectionRepository agentConnectionRepository;
    private final AgentToolCatalogService toolCatalogService;

    private sealed interface EvaluationResult {
        record Created(ToolCallLog log, AccessDecision decision) implements EvaluationResult {}
        record Replay(ToolCallLog log) implements EvaluationResult {}
        record IdConflict(ToolCallLog existing) implements EvaluationResult {}
    }

    /** Idempotency check + ABAC evaluate + create log */
    private EvaluationResult evaluate(UUID agentId, ToolCallRequest request, ToolCallInitiator initiator) {
        Agent agent = agentService.findById(agentId);

        var existing = toolCallLogService.findByExternalIdAndAgentId(request.getId(), agent.getId());
        if (existing.isPresent()) {
            return classifyExisting(existing.get(), request);
        }

        AccessDecision decision = accessEvaluator.evaluate(
                agent.getId(), request.getConnectionId(), PolicyKind.TOOL, request.getName());
        // The tool's own prerequisite: a hidden tool stays refused even when the call names it directly
        // (the agent key, a stale client) and ABAC would have allowed the call.
        String requiredConnector = toolRequirements.requiredConnector(connectorCodeOf(request), request.getName());
        if (decision.allowed() && requiredConnector != null && !ToolAvailability.allows(requiredConnector,
                connectionRepository.findActiveBoundConnectorCodes(agent.getId()))) {
            decision = AccessDecision.deny("Tool '" + request.getName() + "' requires the '"
                    + requiredConnector + "' connector, which is not bound to this agent");
        }
        // params_filter constrains the call's arguments: it is permitted only if they pass the filter.
        if (decision.allowed() && decision.paramsFilter() != null
                && !InputFilterEvaluator.matches(decision.paramsFilter(), request.getInput())) {
            decision = AccessDecision.deny("Tool arguments rejected by params_filter", decision.matchedPolicyId());
        }

        try {
            ToolCallLog log = toolCallLogService.createLog(agent, request,
                    request.getAgentSessionId(), request.getRunId(), decision.accessEffect(), decision.reason(), initiator);
            return new EvaluationResult.Created(log, decision);
        } catch (DataIntegrityViolationException e) {
            // Concurrent insert with the same (agent_id, tool_call_id) — race lost.
            // Re-read and treat as replay or input conflict.
            var raced = toolCallLogService.findByExternalIdAndAgentId(request.getId(), agent.getId())
                    .orElseThrow(() -> e);
            return classifyExisting(raced, request);
        }
    }

    /**
     * The connector the call names — from the request, or derived from the connection exactly as the
     * dispatch does; {@code null} when neither is resolvable, which leaves the call to fail later.
     */
    private String connectorCodeOf(ToolCallRequest request) {
        if (request.getConnectorCode() != null && !request.getConnectorCode().isBlank()) {
            return request.getConnectorCode();
        }
        if (request.getConnectionId() == null || request.getConnectionId().isBlank()) {
            return null;
        }
        try {
            return connectionRepository.findByIdNotDeleted(UUID.fromString(request.getConnectionId()))
                    .map(Connection::getConnectorCode)
                    .orElse(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The same id seen twice: one call retried, or two different calls that collided on the id.
     * «The same» is the tool together with its input — on the input alone a collision would hand one
     * tool's recorded result to another tool's call, which for the many no-argument tools ({@code {}}
     * either way) is not far-fetched. The connector is deliberately out of the comparison: it is
     * optional on the request (derived from the connection when omitted), so a genuine retry may
     * legitimately differ on it, and a false conflict refuses a call that should have run.
     */
    private EvaluationResult classifyExisting(ToolCallLog existing, ToolCallRequest request) {
        boolean sameCall = Objects.equals(existing.getName(), request.getName())
                && JsonUtils.jsonEquals(existing.getInput(), request.getInput());
        return sameCall
                ? new EvaluationResult.Replay(existing)
                : new EvaluationResult.IdConflict(existing);
    }

    /**
     * The agent-key entry point (HTTP {@code POST /agent/tool/call}): the connection must be bound to
     * the agent and usable, the connector code is always derived from the connection, and the tool
     * must belong to what the agent may see on that connection. An existing call id is replayed as-is.
     *
     * <p>Internal callers (gRPC, channels, MCP) go through {@link #processToolCall} directly — their
     * requests are built from trusted data and carry no user-supplied connector code.
     */
    public String processAgentToolCall(UUID agentId, ToolCallRequest request) {
        Agent agent = agentService.findById(agentId);
        if (toolCallLogService.findByExternalIdAndAgentId(request.getId(), agentId).isPresent()) {
            return processToolCall(agentId, request);
        }
        return processToolCall(agentId, validateAgentCall(agent, request));
    }

    private ToolCallRequest validateAgentCall(Agent agent, ToolCallRequest request) {
        String rawConnectionId = request.getConnectionId();
        if (rawConnectionId == null || rawConnectionId.isBlank()) {
            throw new BadRequestStatusException("connectionId is required");
        }
        UUID connectionId;
        try {
            connectionId = UUID.fromString(rawConnectionId.trim());
        } catch (IllegalArgumentException e) {
            throw new BadRequestStatusException("Invalid connectionId: " + rawConnectionId);
        }
        Connection connection = connectionRepository
                .findByIdAndUserIdNotDeleted(connectionId, agent.getUserId())
                .orElseThrow(() -> new NotFoundStatusException("Connection not found: " + connectionId));
        String actualCode = connection.getConnectorCode();
        if (request.getConnectorCode() != null && !request.getConnectorCode().isBlank()
                && !actualCode.equals(request.getConnectorCode())) {
            throw new BadRequestStatusException("connectorCode '" + request.getConnectorCode()
                    + "' does not match connection's connector '" + actualCode + "'");
        }
        if (agentConnectionRepository.findActiveBinding(agent.getId(), connectionId).isEmpty()) {
            throw new NotFoundStatusException("Connection not found: " + connectionId);
        }
        if (!connection.isUsable()) {
            throw new ForbiddenStatusException("Connection is not available: disabled or not authorized");
        }
        if (!toolCatalogService.toolsForConnector(agent.getId(), agent.getUserId(), actualCode, connectionId)
                .containsKey(request.getName())) {
            throw new NotFoundStatusException(
                    "Tool '" + request.getName() + "' is not available for this connection");
        }
        return ToolCallRequest.builder()
                .id(request.getId())
                .connectorCode(actualCode)
                .connectionId(connectionId.toString())
                .name(request.getName())
                .input(request.getInput())
                .agentSessionId(request.getAgentSessionId())
                .runId(request.getRunId())
                .build();
    }

    /**
     * Evaluate + enforce permission + push to connector.
     *
     * <p>Call this outside an active transaction: the tool log is committed inside {@code createLog},
     * so the execution dispatch sees an already-committed row.
     */
    public String processToolCall(UUID agentId, ToolCallRequest request) {
        return switch (evaluate(agentId, request, ToolCallInitiator.AGENT)) {
            case EvaluationResult.Replay(var log) -> {
                // A retry with the same id and input: there is no result yet — we carry the execution through to
                // the end (a crash or disconnect between committing the log and the dispatch); a rare duplicate
                // beats a loss.
                if (log.getAccessEffect() == AccessEffect.ALLOW && log.getFinishAt() == null) {
                    connectorService.pushToConnector(log);
                }
                yield log.getExternalId();
            }
            case EvaluationResult.IdConflict(var ignored) -> throw idConflict(request.getId());
            case EvaluationResult.Created(var log, var decision) -> {
                if (!decision.allowed()) {
                    throw notAuthorized(request, decision.reason());
                }
                connectorService.pushToConnector(log);
                yield log.getExternalId();
            }
        };
    }

    /**
     * Evaluate + enforce permission, and hand the log back instead of dispatching — for a caller that
     * runs the tool itself and answers with the result (the MCP {@code tools/call}). A replay is
     * returned as-is: the caller re-executes, same as the dispatching path does.
     */
    public ToolCallLog authorizeToolCall(UUID agentId, ToolCallRequest request) {
        return authorizeToolCall(agentId, request, ToolCallInitiator.AGENT);
    }

    private ToolCallLog authorizeToolCall(UUID agentId, ToolCallRequest request, ToolCallInitiator initiator) {
        return switch (evaluate(agentId, request, initiator)) {
            case EvaluationResult.Replay(var log) -> log;
            case EvaluationResult.IdConflict(var ignored) -> throw idConflict(request.getId());
            case EvaluationResult.Created(var log, var decision) -> {
                if (!decision.allowed()) {
                    throw notAuthorized(request, decision.reason());
                }
                yield log;
            }
        };
    }

    /** How a call run in place by {@link #callAsAgent} ended for its caller. */
    public sealed interface CallOutcome {
        record Completed(ToolResult result) implements CallOutcome {}
        /** ABAC or {@code params_filter} said no; the message is fit for the caller's user or model. */
        record Refused(String message) implements CallOutcome {}
        /** The wait ran out; the execution goes on and records its outcome in {@code log}. */
        record StillRunning(ToolCallLog log) implements CallOutcome {}
    }

    /**
     * Authorise a call as the agent and run it in place, waiting up to {@code timeout} — for callers that
     * answer with the result themselves ({@code /mcp}, views) rather than delivering it to the agent later.
     * Each call gets a fresh id: these callers have no retry identity of their own.
     *
     * <p>Outside an active transaction, as {@link #authorizeToolCall}.
     */
    public CallOutcome callAsAgent(UUID agentId, String connectorCode, UUID connectionId, String toolName,
                                   Map<String, Object> arguments, Duration timeout, ToolCallInitiator initiator) {
        ToolCallRequest call = ToolCallRequest.builder()
                .id(UUIDUtils.generateUUIDv8().toString())
                .connectorCode(connectorCode)
                .connectionId(connectionId.toString())
                .name(toolName)
                .input(arguments == null ? Map.of() : arguments)
                .build();
        ToolCallLog log;
        try {
            log = authorizeToolCall(agentId, call, initiator);
        } catch (ForbiddenStatusException e) {
            // The caller resolved the tool from a listing a moment ago, so this is params_filter or a policy
            // changed mid-flight — something to show, unlike a transport error.
            return new CallOutcome.Refused(e.getMessage());
        }
        return switch (toolExecutionService.executeWithTimeout(log, timeout)) {
            case ToolExecutionService.WaitOutcome.Completed(var result) -> new CallOutcome.Completed(result);
            case ToolExecutionService.WaitOutcome.StillRunning() -> new CallOutcome.StillRunning(log);
        };
    }

    /** Evaluate permission without execution */
    public AccessEffect checkToolCall(UUID agentId, ToolCallRequest request) {
        return switch (evaluate(agentId, request, ToolCallInitiator.AGENT)) {
            case EvaluationResult.Replay(var log) -> log.getAccessEffect();
            case EvaluationResult.IdConflict(var ignored) -> throw idConflict(request.getId());
            case EvaluationResult.Created(var log, var decision) -> decision.accessEffect();
        };
    }

    private static ForbiddenStatusException notAuthorized(ToolCallRequest request, String reason) {
        return new ForbiddenStatusException(
                "Tool '" + request.getName() + "' is not authorized for this agent: " + reason);
    }

    private static ConflictStatusException idConflict(String externalId) {
        return new ConflictStatusException(
                "Tool use id '" + externalId + "' was reused for a different call");
    }

    /** Get tool use log for agent */
    public ToolCallLog getToolCallLog(UUID agentId, String externalId) {
        return toolCallLogService.findByExternalIdForAgent(externalId, agentId);
    }

    /** Save tool result from agent */
    public ToolCallLog saveToolResult(UUID agentId, IToolResult toolResult) {
        return toolCallLogService.recordOutputByAgent(agentId, toolResult);
    }
}
