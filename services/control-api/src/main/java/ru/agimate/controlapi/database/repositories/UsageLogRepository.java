package ru.agimate.controlapi.database.repositories;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UsageLog;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.projections.RunUsageProjection;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UsageLogRepository extends JpaRepository<UsageLog, UUID> {

    /**
     * Idempotent insert of a fully priced journal record — LLM or tool. The timestamps are explicit
     * here: {@code created_at} is the very mark the meter derived the bucket start from, so the
     * journal tail and the bucket cannot disagree about which 3-hour slot a charge belongs to.
     *
     * @return 1 — a new row (the counters need incrementing), 0 — a duplicate report
     */
    @Modifying
    @Query(value = """
            INSERT INTO usage_log (call_id, run_id, agent_id, user_id, provider_id, model,
                                   input_tokens, output_tokens, cache_read_tokens, cache_write_tokens,
                                   resource, model_purpose, connector_code, tool_name, connection_id,
                                   points, pricing_mode, cost_rub, rub_per_usd,
                                   created_at, updated_at, payer)
            VALUES (:callId, :runId, :agentId, :userId, :providerId, :model,
                    :inputTokens, :outputTokens, :cacheReadTokens, :cacheWriteTokens,
                    :resource, :modelPurpose, :connectorCode, :toolName, :connectionId,
                    :points, :pricingMode, :costRub, :rubPerUsd,
                    :occurredAt, :occurredAt, :payer)
            ON CONFLICT (call_id) DO NOTHING
            """, nativeQuery = true)
    int insertCharge(@Param("callId") String callId,
                     @Param("runId") UUID runId,
                     @Param("agentId") UUID agentId,
                     @Param("userId") UUID userId,
                     @Param("providerId") UUID providerId,
                     @Param("model") String model,
                     @Param("inputTokens") int inputTokens,
                     @Param("outputTokens") int outputTokens,
                     @Param("cacheReadTokens") Integer cacheReadTokens,
                     @Param("cacheWriteTokens") Integer cacheWriteTokens,
                     @Param("resource") String resource,
                     @Param("modelPurpose") String modelPurpose,
                     @Param("connectorCode") String connectorCode,
                     @Param("toolName") String toolName,
                     @Param("connectionId") UUID connectionId,
                     @Param("points") BigDecimal points,
                     @Param("pricingMode") String pricingMode,
                     @Param("costRub") BigDecimal costRub,
                     @Param("rubPerUsd") BigDecimal rubPerUsd,
                     @Param("occurredAt") LocalDateTime occurredAt,
                     @Param("payer") String payer);

    /**
     * Token spend of the given runs, LLM rows only: a tool charge carries no tokens and counting it
     * as a model call would overstate the run's requests. A page of the runs listing is enriched
     * with one call of this rather than a correlated aggregate per row — and it has to be a
     * separate query anyway: the listing selects the trigger's JSONB payload, and Postgres has no
     * equality operator for {@code jsonb}, so that projection cannot carry a GROUP BY.
     */
    @Query("""
            SELECT u.runId AS runId,
                   COALESCE(SUM(u.inputTokens), 0) AS inputTokens,
                   COALESCE(SUM(u.outputTokens), 0) AS outputTokens,
                   COALESCE(SUM(u.cacheReadTokens), 0) AS cacheReadTokens,
                   COALESCE(SUM(u.cacheWriteTokens), 0) AS cacheWriteTokens,
                   COUNT(u) AS calls
            FROM UsageLog u
            WHERE u.runId IN :runIds
              AND u.resource = :resource
            GROUP BY u.runId
            """)
    List<RunUsageProjection> sumByRunIds(@Param("runIds") Collection<UUID> runIds,
                                         @Param("resource") UsageResource resource);

    Optional<UsageLog> findByCallId(String callId);

    /** Per-turn spend: a turn carries the id of the LLM call that produced it. */
    List<UsageLog> findByCallIdIn(Collection<String> callIds);

    // CAST on the date null checks: pgjdbc sends a timestamp bind with an unspecified type oid,
    // and Postgres cannot infer one from a bare "? IS NULL" (42P18).
    /**
     * The admin journal page: every filter is optional, a null {@code payer} means {@code ALL}, and
     * the sort arrives through {@code pageable} — the query carries no {@code ORDER BY} of its own.
     */
    @Query("""
            SELECT u FROM UsageLog u
            WHERE (:payer IS NULL OR u.payer = :payer)
              AND (:userId IS NULL OR u.userId = :userId)
              AND (:agentId IS NULL OR u.agentId = :agentId)
              AND (CAST(:from AS LocalDateTime) IS NULL OR u.createdAt >= :from)
              AND (CAST(:to AS LocalDateTime) IS NULL OR u.createdAt < :to)
            """)
    Page<UsageLog> findForAdmin(@Param("payer") UsagePayer payer,
                                @Param("userId") UUID userId,
                                @Param("agentId") UUID agentId,
                                @Param("from") LocalDateTime from,
                                @Param("to") LocalDateTime to,
                                Pageable pageable);
}
