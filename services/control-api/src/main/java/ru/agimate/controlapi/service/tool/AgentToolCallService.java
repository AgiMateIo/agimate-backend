package ru.agimate.controlapi.service.tool;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.common.util.JsonUtils;
import ru.agimate.common.util.UUIDUtils;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.AccessEffect;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.connectors.core.execution.ToolExecutionService;
import ru.agimate.controlapi.controller.agent.dto.ToolCallRequest;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.ToolCallInitiator;
import ru.agimate.controlapi.service.AgentService;
import ru.agimate.controlapi.service.ConnectorService;
import ru.agimate.controlapi.service.dto.IToolResult;
import ru.agimate.controlapi.service.dto.ToolResult;
import ru.agimate.controlapi.service.tool.ToolCallGate.Mode;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The tool-call lifecycle: idempotency by {@code (agentId, id)}, admission through
 * {@link ToolCallGate}, writing the journal row and handing an admitted call to the transport.
 * The gate owns every access rule; this service never trusts a request field over the stored
 * connection or journal row.
 */
@Service
@RequiredArgsConstructor
public class AgentToolCallService {

    private final AgentService agentService;
    private final ToolCallLogService toolCallLogService;
    private final ConnectorService connectorService;
    private final ToolExecutionService toolExecutionService;
    private final ToolCallGate toolCallGate;

    private sealed interface EvaluationResult {
        record Created(ToolCallLog log, AccessDecision decision) implements EvaluationResult {}
        record Replay(Agent agent, ToolCallLog log) implements EvaluationResult {}
        record IdConflict(ToolCallLog existing) implements EvaluationResult {}
    }

    /** Idempotency check + admission through the gate + journal row. */
    private EvaluationResult evaluate(UUID agentId, ToolCallRequest request, Mode mode, ToolAudience audience,
                                      ToolCallInitiator initiator) {
        Agent agent = agentService.findById(agentId);
        var existing = toolCallLogService.findByExternalIdAndAgentId(request.getId(), agent.getId());
        if (existing.isPresent()) {
            return classifyExisting(agent, existing.get(), request);
        }
        ToolCallGate.Resolved resolved = toolCallGate.evaluate(agent, request, mode, audience);
        try {
            ToolCallLog log = toolCallLogService.createLog(agent, resolved.connection(), request,
                    request.getAgentSessionId(), request.getRunId(),
                    resolved.decision().accessEffect(), resolved.decision().reason(), initiator);
            return new EvaluationResult.Created(log, resolved.decision());
        } catch (DataIntegrityViolationException e) {
            // Concurrent insert with the same (agent_id, tool_call_id) — race lost.
            var raced = toolCallLogService.findByExternalIdAndAgentId(request.getId(), agent.getId())
                    .orElseThrow(() -> e);
            return classifyExisting(agent, raced, request);
        }
    }

    /**
     * The same id seen twice: one call retried, or two different calls that collided on the id.
     * «The same» is the tool together with its input — on the input alone a collision would hand one
     * tool's recorded result to another tool's call, which for the many no-argument tools ({@code {}}
     * either way) is not far-fetched.
     */
    private static EvaluationResult classifyExisting(Agent agent, ToolCallLog existing, ToolCallRequest request) {
        boolean sameCall = Objects.equals(existing.getName(), request.getName())
                && JsonUtils.jsonEquals(existing.getInput(), request.getInput())
                && sameConnection(existing.getConnectionId(), request.getConnectionId());
        return sameCall
                ? new EvaluationResult.Replay(agent, existing)
                : new EvaluationResult.IdConflict(existing);
    }

    /** The same call id names one connection; a different connectionId is a different call, not a retry. */
    private static boolean sameConnection(String storedConnectionId, String requestedConnectionId) {
        if (storedConnectionId == null || requestedConnectionId == null) {
            return false;
        }
        try {
            return UUID.fromString(storedConnectionId).equals(UUID.fromString(requestedConnectionId.trim()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * The agent-key entry point (HTTP {@code POST /agent/tool/call}): the tool audience is the model's.
     * An existing call id is replayed idempotently; an unfinished admitted call is re-validated from
     * its stored row before it may be dispatched again.
     */
    public String processAgentToolCall(UUID agentId, ToolCallRequest request) {
        return processToolCall(agentId, request, ToolAudience.MODEL);
    }

    /**
     * Evaluate + enforce permission + push to connector. The audience is the surface's: the worker
     * and the agent key see MODEL tools, channels ALL.
     *
     * <p>Call this outside an active transaction: the tool log is committed inside {@code createLog},
     * so the execution dispatch sees an already-committed row.
     */
    public String processToolCall(UUID agentId, ToolCallRequest request, ToolAudience audience) {
        return switch (evaluate(agentId, request, Mode.EXECUTE, audience, ToolCallInitiator.AGENT)) {
            case EvaluationResult.Replay(var agent, var log) -> resumeReplay(agent, log, audience);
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
     * A retry with the same id and input: a finished or denied call simply answers with its id; an
     * unfinished admitted call is carried through to the end — but only after the stored row passes
     * the gate again (a binding removed or a connection disabled since must not execute).
     */
    private String resumeReplay(Agent agent, ToolCallLog log, ToolAudience audience) {
        if (log.getAccessEffect() != AccessEffect.ALLOW || log.getFinishAt() != null) {
            return log.getExternalId();
        }
        ToolCallGate.Resolved resolved = toolCallGate.evaluateStored(agent, log, Mode.EXECUTE, audience);
        if (!resolved.decision().allowed()) {
            throw new ForbiddenStatusException("Tool '" + log.getName() + "' is not authorized for this agent: "
                    + resolved.decision().reason());
        }
        connectorService.pushToConnector(log);
        return log.getExternalId();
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
     * Each call gets a fresh id: these callers have no retry identity of their own. The connector code
     * comes from the connection; the audience is the caller surface's (MODEL for MCP, VIEW for views).
     *
     * <p>Outside an active transaction, as {@link #processToolCall}.
     */
    public CallOutcome callAsAgent(UUID agentId, UUID connectionId, String toolName,
                                   Map<String, Object> arguments, Duration timeout, ToolCallInitiator initiator,
                                   ToolAudience audience) {
        Agent agent = agentService.findById(agentId);
        ToolCallRequest call = ToolCallRequest.builder()
                .id(UUIDUtils.generateUUIDv8().toString())
                .connectionId(connectionId.toString())
                .name(toolName)
                .input(arguments == null ? Map.of() : arguments)
                .build();
        ToolCallGate.Resolved resolved;
        try {
            resolved = toolCallGate.evaluate(agent, call, Mode.EXECUTE, audience);
        } catch (ForbiddenStatusException | NotFoundStatusException e) {
            // The caller resolved the tool from a listing a moment ago, so this is a policy or binding
            // changed mid-flight — something to show, unlike a transport error.
            return new CallOutcome.Refused(e.getMessage());
        }
        ToolCallLog log = toolCallLogService.createLog(agent, resolved.connection(), call,
                call.getAgentSessionId(), call.getRunId(), resolved.decision().accessEffect(),
                resolved.decision().reason(), initiator);
        if (!resolved.decision().allowed()) {
            return new CallOutcome.Refused(resolved.decision().reason());
        }
        return switch (toolExecutionService.executeWithTimeout(log, timeout)) {
            case ToolExecutionService.WaitOutcome.Completed(var result) -> new CallOutcome.Completed(result);
            case ToolExecutionService.WaitOutcome.StillRunning() -> new CallOutcome.StillRunning(log);
        };
    }

    /**
     * Evaluate permission without execution — the LOOPBACK protocol ({@code /tool/check}): only a
     * LOOPBACK connector's tool can be checked here. A replay of the same call re-evaluates the
     * decision against the current bindings and policies instead of answering the stored effect.
     */
    public AccessEffect checkToolCall(UUID agentId, ToolCallRequest request) {
        return switch (evaluate(agentId, request, Mode.LOOPBACK_CHECK, ToolAudience.ALL, ToolCallInitiator.AGENT)) {
            case EvaluationResult.Replay(var agent, var log) -> {
                toolCallGate.requireLoopbackResult(agent, log);
                // The stored effect is a decision of the past: a policy or binding may have changed since.
                yield toolCallGate.evaluate(agent, request, Mode.LOOPBACK_CHECK, ToolAudience.ALL)
                        .decision().accessEffect();
            }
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

    /** Save tool result from a LOOPBACK agent — only for calls of a LOOPBACK connector. */
    public ToolCallLog saveToolResult(UUID agentId, IToolResult toolResult) {
        Agent agent = agentService.findById(agentId);
        ToolCallLog log = toolCallLogService.findByExternalIdForAgent(toolResult.getId(), agentId);
        toolCallGate.requireLoopbackResult(agent, log);
        return toolCallLogService.recordOutputByAgent(agentId, toolResult);
    }
}
