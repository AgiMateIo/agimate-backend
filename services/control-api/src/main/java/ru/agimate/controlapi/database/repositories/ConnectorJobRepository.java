package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.ConnectorJob;
import ru.agimate.controlapi.database.enums.ConnectorJobKind;
import ru.agimate.controlapi.database.enums.ConnectorJobPausedReason;
import ru.agimate.controlapi.database.enums.ConnectorJobType;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ConnectorJobRepository extends JpaRepository<ConnectorJob, UUID>,
        JpaSpecificationExecutor<ConnectorJob>, ConnectorJobRepositoryCustom {

    /** Lookup by business key — meaningful for SYSTEM rows only (the reconcile sync, ≤1 row per key). */
    @Query("""
            SELECT t FROM ConnectorJob t
            WHERE t.connectorCode = :connectorCode
              AND ((:connectionId IS NULL AND t.connectionId IS NULL) OR t.connectionId = :connectionId)
              AND t.name = :name
              AND t.kind = ru.agimate.controlapi.database.enums.ConnectorJobKind.SYSTEM
            """)
    Optional<ConnectorJob> findByBusinessKey(
            @Param("connectorCode") String connectorCode,
            @Param("connectionId") String connectionId,
            @Param("name") String name);

    @Modifying
    @Query("""
            DELETE FROM ConnectorJob t
            WHERE t.connectorCode = :connectorCode
              AND ((:connectionId IS NULL AND t.connectionId IS NULL) OR t.connectionId = :connectionId)
            """)
    int deleteByConnectionId(
            @Param("connectorCode") String connectorCode,
            @Param("connectionId") String connectionId);

    /**
     * Deletes SYSTEM rows of a connection_id whose names the connector no longer declares. A
     * re-sync of declarations leaves dynamic jobs (USER/AGENT) untouched.
     */
    @Modifying
    @Query("""
            DELETE FROM ConnectorJob t
            WHERE t.connectorCode = :connectorCode
              AND ((:connectionId IS NULL AND t.connectionId IS NULL) OR t.connectionId = :connectionId)
              AND t.kind = ru.agimate.controlapi.database.enums.ConnectorJobKind.SYSTEM
              AND t.name NOT IN :keepNames
            """)
    int deleteStale(
            @Param("connectorCode") String connectorCode,
            @Param("connectionId") String connectionId,
            @Param("keepNames") Collection<String> keepNames);

    /** Deletes every SYSTEM row of a connection_id — for when the connector declares no jobs at all. */
    @Modifying
    @Query("""
            DELETE FROM ConnectorJob t
            WHERE t.connectorCode = :connectorCode
              AND ((:connectionId IS NULL AND t.connectionId IS NULL) OR t.connectionId = :connectionId)
              AND t.kind = ru.agimate.controlapi.database.enums.ConnectorJobKind.SYSTEM
            """)
    int deleteSystemByConnectionId(
            @Param("connectorCode") String connectorCode,
            @Param("connectionId") String connectionId);

    /** An agent's active (non-COMPLETED) dynamic jobs — for list. */
    @Query("""
            SELECT t FROM ConnectorJob t
            WHERE t.connectorCode = :connectorCode
              AND t.userId = :userId
              AND t.agentId = :agentId
              AND t.status <> ru.agimate.controlapi.database.enums.ConnectorJobStatus.COMPLETED
            ORDER BY t.nextRunAt NULLS FIRST
            """)
    List<ConnectorJob> findActiveByAgent(
            @Param("connectorCode") String connectorCode,
            @Param("userId") UUID userId,
            @Param("agentId") UUID agentId);

    /**
     * Deletes a job with an owner check (user + agent); {@code > 0} means it really was deleted.
     * {@code kind=AGENT} only: through the tool an agent cancels only what it created itself — a
     * USER job addressed to an agent (same {@code agent_id}) can be cancelled by the user alone,
     * through the manage API.
     */
    @Modifying
    @Query("""
            DELETE FROM ConnectorJob t
            WHERE t.id = :id
              AND t.connectorCode = :connectorCode
              AND t.userId = :userId
              AND t.agentId = :agentId
              AND t.kind = ru.agimate.controlapi.database.enums.ConnectorJobKind.AGENT
            """)
    int deleteOwned(
            @Param("id") UUID id,
            @Param("connectorCode") String connectorCode,
            @Param("userId") UUID userId,
            @Param("agentId") UUID agentId);

    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.status = ru.agimate.controlapi.database.enums.ConnectorJobStatus.PENDING,
                t.leaseUntil = NULL,
                t.nextRunAt = :nextRunAt,
                t.lastError = :lastError
            WHERE t.id = :id
            """)
    int complete(@Param("id") UUID id,
                 @Param("nextRunAt") LocalDateTime nextRunAt,
                 @Param("lastError") String lastError);

    /** Every row of a given kind — for the startup re-sync of SYSTEM jobs against connector declarations. */
    List<ConnectorJob> findByKind(ConnectorJobKind kind);

    /**
     * Updates the job's spec only (type/config/args/timeout): a targeted UPDATE — an entity save
     * would clobber {@code status}/{@code lease_until}, which the scheduler writes concurrently.
     */
    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.type = :type,
                t.config = :config,
                t.args = :args,
                t.timeoutSeconds = :timeoutSeconds
            WHERE t.id = :id
            """)
    int updateSpec(@Param("id") UUID id,
                   @Param("type") ConnectorJobType type,
                   @Param("config") Map<String, Object> config,
                   @Param("args") Map<String, Object> args,
                   @Param("timeoutSeconds") Integer timeoutSeconds);

    /**
     * Re-pins a cron row's deadline after the declared expression changed: the pending one was computed
     * from an expression that no longer exists. {@code PENDING} and not paused only — a {@code RUNNING}
     * row recomputes on completion and a paused one on resume, so touching either would race them.
     */
    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.nextRunAt = :nextRunAt,
                t.updatedAt = :now
            WHERE t.id = :id
              AND t.status = ru.agimate.controlapi.database.enums.ConnectorJobStatus.PENDING
              AND t.pausedAt IS NULL
            """)
    int rescheduleCron(@Param("id") UUID id,
                       @Param("nextRunAt") LocalDateTime nextRunAt,
                       @Param("now") LocalDateTime now);

    /**
     * Shutdown release: returns a RUNNING row to PENDING with an immediate {@code next_run_at};
     * {@code last_error} is left alone. The status guard means a ONETIME that managed to finalise
     * ({@code markCompleted}) while racing the shutdown is not resurrected.
     */
    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.status = ru.agimate.controlapi.database.enums.ConnectorJobStatus.PENDING,
                t.leaseUntil = NULL,
                t.nextRunAt = :nextRunAt
            WHERE t.id = :id
              AND t.status = ru.agimate.controlapi.database.enums.ConnectorJobStatus.RUNNING
            """)
    int release(@Param("id") UUID id, @Param("nextRunAt") LocalDateTime nextRunAt);

    /** The one row a session keeps for a job of this name — see {@code ConnectorJobService.scheduleForSession}. */
    Optional<ConnectorJob> findFirstByConnectorCodeAndSessionIdAndName(String connectorCode, UUID sessionId,
                                                                      String name);

    /**
     * Arms a finished ONETIME again, due now. Only a COMPLETED row: a pending one is due already, and
     * a running one will look at the session afresh when it runs.
     */
    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.status = ru.agimate.controlapi.database.enums.ConnectorJobStatus.PENDING,
                t.nextRunAt = :now,
                t.lastError = NULL,
                t.updatedAt = :now
            WHERE t.id = :id
              AND t.status = ru.agimate.controlapi.database.enums.ConnectorJobStatus.COMPLETED
            """)
    int rearm(@Param("id") UUID id, @Param("now") LocalDateTime now);

    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.status = ru.agimate.controlapi.database.enums.ConnectorJobStatus.COMPLETED,
                t.leaseUntil = NULL,
                t.nextRunAt = NULL,
                t.lastError = :lastError
            WHERE t.id = :id
            """)
    int markCompleted(@Param("id") UUID id,
                      @Param("lastError") String lastError);

    /** Removes every job of an agent (dynamic ones plus those addressed to it) — called when an agent is deleted. */
    @Modifying
    @Query("DELETE FROM ConnectorJob t WHERE t.agentId = :agentId")
    int deleteByAgentId(@Param("agentId") UUID agentId);

    /**
     * Pause: a targeted UPDATE of {@code paused_at}/{@code paused_reason} only — an entity save would
     * clobber {@code status}/{@code lease_until}, which the scheduler writes concurrently. The reason
     * is fixed to {@link ConnectorJobPausedReason#USER}: the inactivity sweep writes its own. 0 rows =
     * already paused (idempotent).
     */
    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.pausedAt = :now,
                t.pausedReason = ru.agimate.controlapi.database.enums.ConnectorJobPausedReason.USER,
                t.updatedAt = :now
            WHERE t.id = :id AND t.userId = :userId AND t.pausedAt IS NULL
            """)
    int pause(@Param("id") UUID id, @Param("userId") UUID userId, @Param("now") LocalDateTime now);

    /**
     * Resume with a recomputed {@code next_run_at}; the reason is cleared together with {@code paused_at},
     * whoever caused the pause — a manual resume of an inactivity pause wins. 0 rows = it was not paused
     * (idempotent).
     */
    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.pausedAt = NULL,
                t.pausedReason = NULL,
                t.nextRunAt = :nextRunAt,
                t.updatedAt = :now
            WHERE t.id = :id AND t.userId = :userId AND t.pausedAt IS NOT NULL
            """)
    int resume(@Param("id") UUID id, @Param("userId") UUID userId, @Param("nextRunAt") LocalDateTime nextRunAt,
               @Param("now") LocalDateTime now);

    /**
     * «Run now»: a targeted UPDATE of {@code next_run_at = now} so the scheduler picks the row up on
     * its next tick. {@code PENDING} and not paused only — {@code RUNNING}/{@code COMPLETED}/paused
     * rows are left alone. {@code PENDING} ⟹ {@code lease_until = NULL}, so the lease needs no check.
     * 0 rows = the row is no longer in that state (the scheduler claimed it first, for instance).
     */
    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.nextRunAt = :now
            WHERE t.id = :id AND t.userId = :userId
              AND t.status = ru.agimate.controlapi.database.enums.ConnectorJobStatus.PENDING
              AND t.pausedAt IS NULL
            """)
    int runNow(@Param("id") UUID id, @Param("userId") UUID userId, @Param("now") LocalDateTime now);

    /**
     * Pauses every unfinished job of a frozen user: a COMPLETED one-shot has nothing left to pause
     * (manual pause refuses it too). {@code paused_at} and {@code paused_reason} are written
     * together — the check constraint forbids one without the other.
     */
    @Modifying
    @Query(value = """
            UPDATE connector_jobs j
               SET paused_at = cast(:now AS timestamp),
                   paused_reason = 'INACTIVITY',
                   updated_at = cast(:now AS timestamp)
             WHERE j.paused_at IS NULL
               AND j.status <> 'COMPLETED'
               AND EXISTS (SELECT 1 FROM user_activity a
                            WHERE a.user_id = j.user_id AND a.suspended_at IS NOT NULL)
            """, nativeQuery = true)
    int pauseInactivity(@Param("now") LocalDateTime now);

    /**
     * Jobs the sweep paused whose owner is no longer frozen. A manual pause carries
     * {@link ConnectorJobPausedReason#USER} and is never picked up here.
     */
    @Query("""
            SELECT t FROM ConnectorJob t
            WHERE t.pausedAt IS NOT NULL
              AND t.pausedReason = ru.agimate.controlapi.database.enums.ConnectorJobPausedReason.INACTIVITY
              AND NOT EXISTS (SELECT 1 FROM UserActivity a
                               WHERE a.userId = t.userId AND a.suspendedAt IS NOT NULL)
            """)
    List<ConnectorJob> findInactivityPausedToResume();

    /**
     * Lifts an inactivity pause with the {@code next_run_at} the caller recomputed. The
     * {@code paused_at}/{@code paused_reason} guard means a row already resumed by hand is not
     * touched again.
     */
    @Modifying
    @Query("""
            UPDATE ConnectorJob t
            SET t.pausedAt = NULL,
                t.pausedReason = NULL,
                t.nextRunAt = :nextRunAt,
                t.updatedAt = :now
            WHERE t.id = :id
              AND t.pausedAt IS NOT NULL
              AND t.pausedReason = ru.agimate.controlapi.database.enums.ConnectorJobPausedReason.INACTIVITY
            """)
    int resumeInactivity(@Param("id") UUID id,
                         @Param("nextRunAt") LocalDateTime nextRunAt,
                         @Param("now") LocalDateTime now);
}
