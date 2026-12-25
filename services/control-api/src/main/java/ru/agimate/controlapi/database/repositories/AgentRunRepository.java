package ru.agimate.controlapi.database.repositories;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.AgentRun;
import ru.agimate.controlapi.database.enums.RunStatus;
import ru.agimate.controlapi.database.projections.AgentRequestExchangeProjection;
import ru.agimate.controlapi.database.projections.AgentRequestRunProjection;
import ru.agimate.controlapi.database.projections.AgentRunProjection;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AgentRunRepository extends JpaRepository<AgentRun, UUID> {

    /** Which connector's trigger started the run — the run's origin, e.g. {@code webchat}. */
    @Query("SELECT r.triggerLog.connectorCode FROM AgentRun r WHERE r.id = :runId")
    Optional<String> findTriggerConnectorCode(@Param("runId") UUID runId);

    // REQUIRES_NEW: the calls arrive from bare gRPC threads (Hibernate rejects @Modifying with no TX) and must
    // not inherit a caller's readOnly transaction — a short writing TX of its own is correct from any context.
    /** The run's sign of life: any of its RPCs extends the activity mark (only while RUNNING). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Modifying
    @Query("""
            UPDATE AgentRun t
            SET t.lastActivityAt = :now
            WHERE t.id = :runId
              AND t.status = ru.agimate.controlapi.database.enums.RunStatus.RUNNING
            """)
    int touchActivity(@Param("runId") UUID runId, @Param("now") LocalDateTime now);

    /**
     * Sweeper for stuck runs: RUNNING with no sign of life for longer than the threshold → FAILED
     * (the worker died silently, without a SaveMessage(ERROR)). Nothing else hears about such a run,
     * so the ids come back: a subagent's conversation is waiting for exactly this answer.
     *
     * <p>One already asked to stop goes to CANCELLED instead ({@link #cancelStaleRequested}) — hence
     * the {@code cancel_requested_at IS NULL} here.
     *
     * <p>Native and unannotated: {@code UPDATE … RETURNING} yields rows, which JPQL cannot express and
     * {@code @Modifying} would discard. It runs in the caller's transaction like any read.
     */
    @Query(value = """
            UPDATE agent_runs
            SET status = 'FAILED', error = :error, updated_at = :now
            WHERE status = 'RUNNING'
              AND cancel_requested_at IS NULL
              AND last_activity_at < :cutoff
            RETURNING id
            """, nativeQuery = true)
    List<UUID> failStaleRunning(@Param("cutoff") LocalDateTime cutoff, @Param("error") String error,
                                @Param("now") LocalDateTime now);

    /** Asked to stop, then silent: the worker died before a seam, and the intent explains it better than silence. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AgentRun t
            SET t.status = ru.agimate.controlapi.database.enums.RunStatus.CANCELLED
            WHERE t.status = ru.agimate.controlapi.database.enums.RunStatus.RUNNING
              AND t.cancelRequestedAt IS NOT NULL
              AND t.lastActivityAt < :cutoff
            """)
    int cancelStaleRequested(@Param("cutoff") LocalDateTime cutoff);

    /** Only a live run is touched: a terminal one has already happened, which is what makes this idempotent. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AgentRun t
            SET t.cancelRequestedAt = :now
            WHERE t.id = :runId
              AND t.cancelRequestedAt IS NULL
              AND t.status IN (ru.agimate.controlapi.database.enums.RunStatus.ENQUEUED,
                               ru.agimate.controlapi.database.enums.RunStatus.RUNNING)
            """)
    int requestCancel(@Param("runId") UUID runId, @Param("now") LocalDateTime now);

    /** Every live run of a session, queued ones included — otherwise the next starts a second later. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AgentRun t
            SET t.cancelRequestedAt = :now
            WHERE t.sessionId = :sessionId
              AND t.cancelRequestedAt IS NULL
              AND t.status IN (ru.agimate.controlapi.database.enums.RunStatus.ENQUEUED,
                               ru.agimate.controlapi.database.enums.RunStatus.RUNNING)
            """)
    int requestCancelBySession(@Param("sessionId") UUID sessionId, @Param("now") LocalDateTime now);

    /**
     * The same for the subagents of a conversation: stopping a conversation stops the work it
     * delegated, or the children would keep spending tokens on an answer nobody is waiting for.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE agent_runs
            SET cancel_requested_at = :now, updated_at = :now
            WHERE session_id IN (SELECT id FROM agent_sessions WHERE parent_session_id = :sessionId)
              AND cancel_requested_at IS NULL
              AND status IN ('ENQUEUED', 'RUNNING')
            """, nativeQuery = true)
    int requestCancelByParentSession(@Param("sessionId") UUID sessionId, @Param("now") LocalDateTime now);

    /**
     * Claim the delivery of a subagent run's report: both the channel output and the stale-run
     * sweeper may try, and only the first one delivers.
     *
     * @return 1 when this call claimed it
     */
    // No clearAutomatically: the caller keeps reading the child run (its lazy agent) after the claim.
    @Modifying
    @Query("""
            UPDATE AgentRun t
            SET t.reportedAt = :now, t.updatedAt = :now
            WHERE t.id = :runId
              AND t.reportedAt IS NULL
            """)
    int claimReport(@Param("runId") UUID runId, @Param("now") LocalDateTime now);

    /** The run owned by the agent; a foreign or missing run is the same empty result. */
    @Query("SELECT r FROM AgentRun r WHERE r.id = :id AND r.agent.id = :agentId")
    Optional<AgentRun> findByIdAndAgentId(@Param("id") UUID id, @Param("agentId") UUID agentId);

    /** Read on every seam RPC, so it selects one column rather than the row. */
    @Query("SELECT t.cancelRequestedAt IS NOT NULL FROM AgentRun t WHERE t.id = :runId")
    Boolean isCancelRequested(@Param("runId") UUID runId);

    /** One column for the steering decision at the claimed run's own ack — the main's outcome. */
    @Query("SELECT t.status FROM AgentRun t WHERE t.id = :runId")
    Optional<RunStatus> findStatusById(@Param("runId") UUID runId);

    /**
     * The runs of a session that may be waiting right now: exactly the ones a {@code run_events}
     * notification is addressed to. A stopped run is still RUNNING until a seam reads the flag, and it
     * is still worth notifying — the wait ends sooner.
     */
    @Query("""
            SELECT t.id FROM AgentRun t
            WHERE t.sessionId = :sessionId
              AND t.status = ru.agimate.controlapi.database.enums.RunStatus.RUNNING
            """)
    List<UUID> findRunningIdsBySession(@Param("sessionId") UUID sessionId);

    /** The same across a conversation and its children — a stopped conversation stops delegated work. */
    @Query("""
            SELECT t.id FROM AgentRun t
            WHERE t.sessionId IN :sessionIds
              AND t.status = ru.agimate.controlapi.database.enums.RunStatus.RUNNING
            """)
    List<UUID> findRunningIdsBySessionIn(@Param("sessionIds") Collection<UUID> sessionIds);

    /**
     * Steering claim: the ENQUEUED runs of the main's session that are strictly younger than the
     * main, oldest first. Native — JPQL has no row comparison, and {@code (created_at, id)} is the
     * queue's execution order ({@code id} is a uuidv7, the tiebreak within one timestamp). An older
     * ENQUEUED run is never taken: absorbing it would reorder the conversation. Re-claim by the same
     * main is allowed for the <b>unconfirmed</b> only ({@code main_run_id = :mainRunId AND
     * steered_at IS NULL}): a replayed seam re-fetches what a crash may have kept out of the model's
     * sight, while a confirmed row never comes back — the claimed run stays ENQUEUED until the main
     * finishes, so without the {@code steered_at} guard every later seam would absorb the same
     * message again. A claim left by a dead main keeps other mains out, and the run simply executes
     * when its turn comes. A run already asked to stop is not absorbed — the user cancelled that
     * message, answering it would override the stop.
     */
    @Query(value = """
            SELECT * FROM agent_runs
            WHERE session_id = :sessionId
              AND agent_id = :agentId
              AND status = 'ENQUEUED'
              AND cancel_requested_at IS NULL
              AND steered_at IS NULL
              AND (main_run_id IS NULL OR main_run_id = :mainRunId)
              AND (created_at, id) > (:mainCreatedAt, :mainRunId)
            ORDER BY created_at, id
            """, nativeQuery = true)
    List<AgentRun> findSteerable(@Param("sessionId") UUID sessionId,
                                 @Param("agentId") UUID agentId,
                                 @Param("mainRunId") UUID mainRunId,
                                 @Param("mainCreatedAt") LocalDateTime mainCreatedAt);

    /** Absorption confirmed: only rows this main actually claimed, idempotently (a replay re-stamps nothing). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AgentRun t
            SET t.steeredAt = :now
            WHERE t.id IN :runIds
              AND t.mainRunId = :mainRunId
              AND t.steeredAt IS NULL
            """)
    int markSteered(@Param("runIds") Collection<UUID> runIds,
                    @Param("mainRunId") UUID mainRunId,
                    @Param("now") LocalDateTime now);

    // CAST on the since/until null checks: pgjdbc sends a timestamp bind with an unspecified type
    // oid, and Postgres cannot infer one from a bare "? IS NULL" (42P18).
    /**
     * Listing for the runs view: a run joined to the event that produced it. Every filter is
     * optional — {@code agentId} included, so the same query serves «this agent's runs», «this
     * session's runs» and «who handled this event». {@code name} is a case-insensitive substring
     * over the trigger's name, {@code originRunId} — «what did this run cause». {@code userId} is not
     * a filter but the ownership gate.
     *
     * <p>{@code runId} is here so that reading one run is this same query narrowed to a key, rather
     * than a second copy of the projection: a row of the listing and a run's details are the same
     * fields, and two copies would drift the first time one of them gains another.
     */
    @Query("""
            SELECT a.id AS id, tl.id AS triggerLogId, tl.connectorCode AS connectorCode,
                   tl.connectionId AS connectionId, tl.externalId AS externalId, tl.name AS name,
                   tl.occurredAt AS occurredAt, tl.input AS input,
                   a.status AS status, a.result AS result, a.error AS error,
                   a.sessionId AS sessionId, a.mainRunId AS mainRunId, a.steeredAt AS steeredAt,
                   a.originRunId AS originRunId,
                   a.turnsIntact AS turnsIntact,
                   (SELECT COUNT(t) FROM AgentRunTurn t WHERE t.runId = a.id AND t.turnIndex >= 0) AS turnsCount,
                   CASE WHEN p.runId IS NULL THEN false ELSE true END AS hasPrompt,
                   a.lastActivityAt AS lastActivityAt, a.createdAt AS createdAt
            FROM AgentRun a
            JOIN a.triggerLog tl
            LEFT JOIN AgentRunPrompt p ON p.runId = a.id
            WHERE tl.userId = :userId
            AND (:runId IS NULL OR a.id = :runId)
            AND (:agentId IS NULL OR a.agent.id = :agentId)
            AND (:sessionId IS NULL OR a.sessionId = :sessionId)
            AND (:triggerLogId IS NULL OR tl.id = :triggerLogId)
            AND (:connectorCode IS NULL OR tl.connectorCode = :connectorCode)
            AND (:connectionId IS NULL OR tl.connectionId = :connectionId)
            AND (:name IS NULL OR LOWER(tl.name) LIKE LOWER(CONCAT('%', CAST(:name AS string), '%')))
            AND (:status IS NULL OR a.status = :status)
            AND (:originRunId IS NULL OR a.originRunId = :originRunId)
            AND (CAST(:since AS LocalDateTime) IS NULL OR a.createdAt >= :since)
            AND (CAST(:until AS LocalDateTime) IS NULL OR a.createdAt <= :until)
            ORDER BY a.createdAt DESC
            """)
    Page<AgentRunProjection> findRunsWithFilters(@Param("userId") UUID userId,
                                                @Param("runId") UUID runId,
                                                @Param("agentId") UUID agentId,
                                                @Param("sessionId") UUID sessionId,
                                                @Param("triggerLogId") UUID triggerLogId,
                                                @Param("connectorCode") String connectorCode,
                                                @Param("connectionId") String connectionId,
                                                @Param("name") String name,
                                                @Param("status") RunStatus status,
                                                @Param("since") LocalDateTime since,
                                                @Param("until") LocalDateTime until,
                                                @Param("originRunId") UUID originRunId,
                                                Pageable pageable);

    /**
     * The session's finished runs, newest first — the window of history is counted in these. Two
     * conditions, two different facts: a terminal status means the run is over (an unfinished one has
     * no business in the history of the next), {@code turnsIntact} that its turn ledger can be
     * replayed. FAILED stays out: its transcript breaks off mid-air.
     */
    @Query("""
            SELECT t.id FROM AgentRun t
            WHERE t.sessionId = :sessionId
              AND t.turnsIntact = true
              AND t.status IN (ru.agimate.controlapi.database.enums.RunStatus.DONE,
                               ru.agimate.controlapi.database.enums.RunStatus.CANCELLED)
            ORDER BY t.createdAt DESC
            """)
    List<UUID> findHistoryRunIds(@Param("sessionId") UUID sessionId, Pageable pageable);

    /**
     * Runs of request threads, oldest first — what a listing of requests folds into a state. Every
     * run of the thread is taken, not only {@code request_received}: an answer given while a
     * detached call is pending is interim, and the report then rides the {@code tool_completed} run
     * that finishes the work.
     */
    @Query("""
            SELECT r.sessionId AS sessionId, r.id AS id, tl.name AS name, r.status AS status,
                   r.steeredAt AS steeredAt, r.cancelRequestedAt AS cancelRequestedAt,
                   r.reportedAt AS reportedAt, r.createdAt AS createdAt,
                   r.lastActivityAt AS lastActivityAt, r.updatedAt AS updatedAt,
                   r.result AS result, r.error AS error
            FROM AgentRun r JOIN r.triggerLog tl
            WHERE r.sessionId IN :sessionIds
            ORDER BY r.createdAt, r.id
            """)
    List<AgentRequestRunProjection> findRequestRuns(@Param("sessionIds") Collection<UUID> sessionIds);

    /** The same runs of one thread, with the trigger payload — the request as it was handed over. */
    @Query("""
            SELECT r.sessionId AS sessionId, r.id AS id, tl.name AS name, r.status AS status,
                   r.steeredAt AS steeredAt, r.cancelRequestedAt AS cancelRequestedAt,
                   r.reportedAt AS reportedAt, r.createdAt AS createdAt,
                   r.lastActivityAt AS lastActivityAt, r.updatedAt AS updatedAt,
                   r.result AS result, r.error AS error, tl.input AS input
            FROM AgentRun r JOIN r.triggerLog tl
            WHERE r.sessionId = :sessionId
            ORDER BY r.createdAt, r.id
            """)
    List<AgentRequestExchangeProjection> findExchangeRuns(@Param("sessionId") UUID sessionId);

    /**
     * Which of these sessions are busy right now — the «agent is working» mark of a listing: a live
     * run, or a run whose loop has ended while a detached tool call is still to be delivered (the
     * result comes back as a {@code tool_completed} run, so the work is not over).
     *
     * <p>{@code RUNNING} is taken at face value: a run gone silent is swept into FAILED. {@code
     * ENQUEUED} and a pending detached call are trusted only while young — nothing sweeps a run the
     * worker never took or a call orphaned by a restart, so without the window the mark would burn
     * forever. The window is the sweeper's own threshold. A stopped run's delivery is suppressed and
     * never lands, so its pending calls do not count. {@link #isSessionBusyExcept} and
     * {@code AgentSessionRepository.countWorkingChildren} apply the same rule.
     */
    @Query(value = """
            SELECT DISTINCT r.session_id FROM agent_runs r
            WHERE r.session_id IN (:sessionIds)
              AND (r.status = 'RUNNING'
                   OR (r.status = 'ENQUEUED' AND r.created_at > :liveSince)
                   OR (r.cancel_requested_at IS NULL
                       AND EXISTS (SELECT 1 FROM tool_call_logs t
                                   WHERE t.run_id = r.id
                                     AND t.detached_at IS NOT NULL
                                     AND t.delivered_at IS NULL
                                     AND t.created_at > :liveSince)))
            """, nativeQuery = true)
    List<UUID> findLiveSessionIds(@Param("sessionIds") Collection<UUID> sessionIds,
                                  @Param("liveSince") LocalDateTime liveSince);

    /**
     * Whether a session has work left besides {@code runId}: another live run (not absorbed, not
     * stopped), or a pending detached call of any of its runs — {@code runId}'s own included, since a
     * run that detached a call and then answered has not finished its work. A subagent's answer
     * given while its session is busy is an interim one and is not reported.
     */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM agent_runs r
                           WHERE r.session_id = :sessionId
                             AND r.id <> :runId
                             AND r.steered_at IS NULL
                             AND r.cancel_requested_at IS NULL
                             AND (r.status = 'RUNNING'
                                  OR (r.status = 'ENQUEUED' AND r.created_at > :liveSince)))
                OR EXISTS (SELECT 1 FROM tool_call_logs t
                           JOIN agent_runs r ON r.id = t.run_id
                           WHERE r.session_id = :sessionId
                             AND r.cancel_requested_at IS NULL
                             AND t.detached_at IS NOT NULL
                             AND t.delivered_at IS NULL
                             AND t.created_at > :liveSince)
            """, nativeQuery = true)
    boolean isSessionBusyExcept(@Param("sessionId") UUID sessionId,
                                @Param("runId") UUID runId,
                                @Param("liveSince") LocalDateTime liveSince);

    /**
     * The same liveness folded per agent and narrowed to one connector: a contact row of the
     * messenger must light up for the chat the user is looking at, not for a scheduled run that is
     * talking to Telegram at the same moment.
     */
    @Query("""
            SELECT DISTINCT t.agent.id FROM AgentRun t, AgentSession s
            WHERE s.id = t.sessionId
              AND s.connectorCode = :connectorCode
              AND t.agent.id IN :agentIds
              AND (t.status = ru.agimate.controlapi.database.enums.RunStatus.RUNNING
                   OR (t.status = ru.agimate.controlapi.database.enums.RunStatus.ENQUEUED
                       AND t.createdAt > :enqueuedSince))
            """)
    List<UUID> findLiveAgentIds(@Param("agentIds") Collection<UUID> agentIds,
                                @Param("connectorCode") String connectorCode,
                                @Param("enqueuedSince") LocalDateTime enqueuedSince);

    /** Runs of a session still waiting for their turn — the backlog behind a queue partition. */
    @Query("""
            SELECT COUNT(t) FROM AgentRun t
            WHERE t.sessionId = :sessionId
              AND t.status = ru.agimate.controlapi.database.enums.RunStatus.ENQUEUED
            """)
    long countEnqueuedBySession(@Param("sessionId") UUID sessionId);

    /** Which of these sessions have a run executing right now. */
    @Query("""
            SELECT DISTINCT r.sessionId FROM AgentRun r
            WHERE r.sessionId IN :sessionIds
              AND r.status = ru.agimate.controlapi.database.enums.RunStatus.RUNNING
            """)
    List<UUID> findSessionsWithRunningRuns(@Param("sessionIds") Collection<UUID> sessionIds);
}
