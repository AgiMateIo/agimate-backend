package ru.agimate.controlapi.service.tool;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.PageRequests;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.controller.manage.dto.ToolCallLogResponse;
import ru.agimate.controlapi.controller.manage.dto.ToolCallStatus;
import ru.agimate.controlapi.abac.AccessEffect;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentRun;
import ru.agimate.controlapi.database.entities.App;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.enums.ToolCallInitiator;
import ru.agimate.controlapi.database.repositories.AgentRunRepository;
import ru.agimate.controlapi.database.repositories.AgentSessionRepository;
import ru.agimate.controlapi.database.repositories.ToolCallLogRepository;
import ru.agimate.controlapi.service.dto.IToolResult;
import ru.agimate.controlapi.service.dto.IToolCall;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ToolCallLogService {

    private final ToolCallLogRepository toolCallLogRepository;
    private final AgentRunRepository agentRunRepository;
    private final AgentSessionRepository agentSessionRepository;

    public Optional<ToolCallLog> findByExternalIdAndAgentId(String externalId, UUID agentId) {
        return toolCallLogRepository.findByExternalIdAndAgentId(externalId, agentId);
    }

    /** The journal rows of a page's calls, in one query — the ids of one agent's calls are unique. */
    public List<ToolCallLog> findByAgentIdAndExternalIdIn(UUID agentId, Collection<String> externalIds) {
        return externalIds.isEmpty() ? List.of()
                : toolCallLogRepository.findByAgentIdAndExternalIdIn(agentId, externalIds);
    }

    /** Live detached calls of the agent, younger than {@code cutoff} — the MCP task cap reads this. */
    public long countLiveDetached(UUID agentId, LocalDateTime cutoff) {
        return toolCallLogRepository.countLiveDetached(agentId, cutoff);
    }

    /**
     * Cooperative cancel: the stamp lands only while the call runs. {@code false} — the call had
     * already finished (or cancel was already requested); the caller acks either way, cancellation
     * promises nothing.
     */
    @Transactional
    public boolean requestCancel(UUID id) {
        return toolCallLogRepository.markCancelRequested(id, LocalDateTime.now()) > 0;
    }

    /**
     * The single dispatch of a non-replayable call. {@code true} — this attempt owns the row and may
     * run the tool; {@code false} — it was already dispatched (or finalized), and this attempt must
     * neither execute nor write. The guarded UPDATE decides the winner in the database.
     */
    @Transactional
    public boolean claimDispatch(UUID id, Duration executionTimeout) {
        LocalDateTime now = LocalDateTime.now();
        return toolCallLogRepository.claimDispatch(id, now, now.plus(executionTimeout)) > 0;
    }

    /** Best-effort re-check after the claim: the row may have been finalized before the tool started. */
    public boolean isUnfinished(UUID id) {
        return toolCallLogRepository.existsByIdAndFinishAtIsNull(id);
    }

    /** Whether the row was claimed by some attempt — the owner of a future outcome, not this caller. */
    public boolean isDispatched(UUID id) {
        return toolCallLogRepository.existsByIdAndDispatchAtIsNotNull(id);
    }

    /**
     * The single finalizer of a non-replayable call. {@code true} — this caller owns the outcome and
     * may deliver it; {@code false} — the row was already finalized, so the result is late and must
     * neither overwrite the stored one nor be delivered again.
     */
    @Transactional
    public boolean finishNonReplayable(UUID id, IToolResult result) {
        return toolCallLogRepository.finishNonReplayable(
                id, LocalDateTime.now(), result.getOutput(), result.getError()) > 0;
    }

    /**
     * Rows recovery must look at: expired unfinished dispatches and finished detached results whose
     * delivery never happened. The filters live in the query; {@code now} is the deadline boundary.
     */
    public List<ToolCallLog> findRecoverableDispatches(LocalDateTime now, int limit) {
        return toolCallLogRepository.findRecoverableDispatches(now, PageRequest.of(0, limit));
    }

    /** The resolved run/session context: both are owned by the log's agent or absent. */
    private record CallContext(UUID runId, String agentSessionId) {}

    /**
     * The journal row is the trusted state every downstream consumer reads (run events, cancel flag,
     * usage, connector env), so the connector code and connection come from the resolved connection,
     * and {@code runId}/{@code agentSessionId} are checked to belong to the agent. Malformed UUIDs
     * are ignored as absent; a well-formed id of another agent or a missing one is 404.
     */
    @Transactional
    public ToolCallLog createLog(Agent agent, Connection connection, IToolCall toolCall, String agentSessionId,
                                String runId, AccessEffect effect, String error, ToolCallInitiator initiator) {
        CallContext context = resolveCallContext(agent.getId(), agentSessionId, runId);
        var toolCallLog = ToolCallLog.builder()
                .agentId(agent.getId())
                .userId(agent.getUserId())
                .connectorCode(connection.getConnectorCode())
                .connectionId(connection.getId().toString())
                .externalId(toolCall.getId())
                .name(toolCall.getName())
                .input(toolCall.getInput())
                .agentSessionId(context.agentSessionId())
                .runId(context.runId())
                .accessEffect(effect)
                .error(error)
                .initiator(initiator)
                .build();

        return toolCallLogRepository.save(toolCallLog);
    }

    private CallContext resolveCallContext(UUID agentId, String rawSessionId, String rawRunId) {
        UUID runId = parseUuidOrNull(rawRunId);
        if (runId != null) {
            AgentRun run = agentRunRepository.findByIdAndAgentId(runId, agentId)
                    .orElseThrow(() -> new NotFoundStatusException("Run not found: " + runId));
            UUID requestedSession = parseUuidOrNull(rawSessionId);
            if (requestedSession != null && !requestedSession.equals(run.getSessionId())) {
                throw new BadRequestStatusException("agentSessionId does not match the session of run " + runId);
            }
            return new CallContext(runId, run.getSessionId() == null ? null : run.getSessionId().toString());
        }
        UUID sessionId = parseUuidOrNull(rawSessionId);
        if (sessionId == null) {
            return new CallContext(null, null);
        }
        if (!agentSessionRepository.existsByIdAndAgentId(sessionId, agentId)) {
            throw new NotFoundStatusException("Session not found: " + sessionId);
        }
        return new CallContext(null, sessionId.toString());
    }

    /** A string UUID, or {@code null} when it is absent or not a UUID (the tool is outside a run). */
    private static UUID parseUuidOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Record a tool call's result that arrived from an app. The app correlates by the log's PK
     * ({@code tool_call_logs.id}, globally unique) — so the result is unambiguously tied to its log even
     * when several agents share one app (their {@code external_id}s may coincide). Ownership is checked
     * by {@code connectionId == app.id}.
     */
    @Transactional
    public ToolCallLog recordOutputFromApp(App app, IToolResult toolResult) {
        UUID logId;
        try {
            logId = UUID.fromString(toolResult.getId());
        } catch (IllegalArgumentException e) {
            throw new BadRequestStatusException("Invalid tool call id: " + toolResult.getId());
        }

        var toolCallLog = toolCallLogRepository.findById(logId)
                .orElseThrow(() -> new NotFoundStatusException("ToolCallLog", toolResult.getId()));

        if (!app.getId().toString().equals(toolCallLog.getConnectionId())) {
            throw new ForbiddenStatusException("Incorrect app");
        }

        toolCallLog.applyResult(toolResult);
        return toolCallLogRepository.save(toolCallLog);
    }

    /**
     * Record the outcome of a call the caller already holds — addressed by the log's PK, never by
     * {@code external_id}: that one is unique per agent, not globally (the same reason the app path
     * correlates by PK).
     */
    @Transactional
    public ToolCallLog recordOutput(UUID logId, IToolResult toolResult) {
        var toolCallLog = toolCallLogRepository.findById(logId)
                .orElseThrow(() -> new NotFoundStatusException("ToolCallLog", logId.toString()));

        toolCallLog.applyResult(toolResult);
        return toolCallLogRepository.save(toolCallLog);
    }

    /**
     * The worker stops waiting for the call: stamps {@code detached_at} unless the call finished
     * first. Returns the row after the attempt — the caller reads the outcome off it:
     * {@code detachedAt != null} means detached (fresh or an idempotent replay), otherwise
     * {@code finishAt} is set and the result is handed back instead. The guarded UPDATE plus the
     * row lock it takes settle the race with a concurrent {@code recordOutput}; both fields are
     * monotonic, so the re-read cannot contradict the stamp.
     */
    @Transactional
    public ToolCallLog detach(UUID agentId, String externalId) {
        toolCallLogRepository.markDetached(agentId, externalId, LocalDateTime.now());
        return toolCallLogRepository.findByExternalIdAndAgentId(externalId, agentId)
                .orElseThrow(() -> new NotFoundStatusException("ToolCallLog", externalId));
    }

    @Transactional
    public ToolCallLog recordOutputByAgent(UUID agentId, IToolResult toolResult) {
        var toolCallLog = getForAgent(toolResult.getId(), agentId);

        if (toolCallLog.getAccessEffect() != AccessEffect.ALLOW) {
            throw new ForbiddenStatusException("Cannot record output for denied tool use");
        }

        toolCallLog.applyResult(toolResult);
        return toolCallLogRepository.save(toolCallLog);
    }

    public ToolCallLog findByExternalIdForAgent(String externalId, UUID agentId) {
        return getForAgent(externalId, agentId);
    }

    public Page<ToolCallLogResponse> getToolCallLogs(UUID userId, UUID agentId, String connectorCode,
                                                     String connectionId, AccessEffect accessEffect,
                                                     String name, ToolCallStatus status, int page, int size) {
        var pageable = PageRequests.of(page, size);
        return toolCallLogRepository.findWithFilters(
                        userId, agentId,
                        blankToNull(connectorCode), blankToNull(connectionId),
                        accessEffect, blankToNull(name),
                        status != null ? status.name() : null,
                        null, null,
                        pageable)
                .map(ToolCallLogResponse::from);
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    /**
     * {@code external_id} is unique per agent, so the agent is part of the address, not a check
     * applied after a global lookup: two agents may legitimately hold the same id, and looking it up
     * without the owner returns an arbitrary row of the two — or fails outright. Someone else's call
     * is therefore «not found» rather than «forbidden»: the caller is not entitled to learn it exists.
     */
    private ToolCallLog getForAgent(String externalId, UUID agentId) {
        return toolCallLogRepository.findByExternalIdAndAgentId(externalId, agentId)
                .orElseThrow(() -> new NotFoundStatusException("ToolCallLog", externalId));
    }
}
