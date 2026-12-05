package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.LlmUsageLog;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.projections.ProviderUsageSumProjection;
import ru.agimate.controlapi.database.projections.RunUsageProjection;
import ru.agimate.controlapi.database.projections.UsageSumProjection;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface LlmUsageLogRepository extends JpaRepository<LlmUsageLog, UUID> {

    /**
     * Idempotent insert of a journal record: a repeat by {@code call_id} is silently ignored.
     * {@code id}/{@code created_at}/{@code updated_at} come from database defaults.
     *
     * @return 1 — a new row (the counters need incrementing), 0 — a duplicate report
     */
    @Modifying
    @Query(value = """
            INSERT INTO llm_usage_log (call_id, run_id, agent_id, user_id, llm_provider_id, model,
                                       input_tokens, output_tokens, cache_read_tokens, cache_write_tokens)
            VALUES (:callId, :runId, :agentId, :userId, :providerId, :model,
                    :inputTokens, :outputTokens, :cacheReadTokens, :cacheWriteTokens)
            ON CONFLICT (call_id) DO NOTHING
            """, nativeQuery = true)
    int insertIgnoreDuplicate(@Param("callId") String callId,
                              @Param("runId") UUID runId,
                              @Param("agentId") UUID agentId,
                              @Param("userId") UUID userId,
                              @Param("providerId") UUID providerId,
                              @Param("model") String model,
                              @Param("inputTokens") int inputTokens,
                              @Param("outputTokens") int outputTokens,
                              @Param("cacheReadTokens") Integer cacheReadTokens,
                              @Param("cacheWriteTokens") Integer cacheWriteTokens);

    /**
     * Idempotent insert of a fully priced journal record — LLM or tool. The timestamps are explicit
     * here, unlike {@link #insertIgnoreDuplicate}: {@code created_at} is the very mark the meter
     * derived the bucket start from, so the journal tail and the bucket cannot disagree about which
     * 3-hour slot a charge belongs to.
     *
     * @return 1 — a new row (the counters need incrementing), 0 — a duplicate report
     */
    @Modifying
    @Query(value = """
            INSERT INTO llm_usage_log (call_id, run_id, agent_id, user_id, llm_provider_id, model,
                                       input_tokens, output_tokens, cache_read_tokens, cache_write_tokens,
                                       resource, model_purpose, connector_code, tool_name, connection_id,
                                       points, pricing_mode, cost_rub, rub_per_usd,
                                       created_at, updated_at)
            VALUES (:callId, :runId, :agentId, :userId, :providerId, :model,
                    :inputTokens, :outputTokens, :cacheReadTokens, :cacheWriteTokens,
                    :resource, :modelPurpose, :connectorCode, :toolName, :connectionId,
                    :points, :pricingMode, :costRub, :rubPerUsd,
                    :occurredAt, :occurredAt)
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
                     @Param("occurredAt") LocalDateTime occurredAt);

    /**
     * Journal tail of a provider over {@code [from, to)}: the part of a sliding window that no whole
     * bucket covers. Points and tokens are the same quantities the counters accumulate, so a window
     * is buckets plus this tail. The bounds are half-open on purpose — the tail ends exactly where
     * the first full bucket begins. {@code provider_id} keeps its historical name until the rename.
     */
    @Query(value = """
            SELECT COALESCE(SUM(points), 0) AS points,
                   COALESCE(SUM(input_tokens + output_tokens + COALESCE(cache_write_tokens, 0)), 0)
                       AS tokens,
                   COUNT(*) AS requests
            FROM llm_usage_log
            WHERE user_id = :userId
              AND llm_provider_id = :providerId
              AND resource = 'LLM'
              AND created_at >= :from AND created_at < :to
            """, nativeQuery = true)
    UsageSumProjection sumByProvider(@Param("userId") UUID userId,
                                     @Param("providerId") UUID providerId,
                                     @Param("from") LocalDateTime from,
                                     @Param("to") LocalDateTime to);

    /**
     * Journal tail of one model purpose across the given providers; {@code providerIds} must be
     * non-empty — a native {@code IN (:providerIds)} renders {@code IN ()} otherwise.
     */
    @Query(value = """
            SELECT COALESCE(SUM(points), 0) AS points,
                   COALESCE(SUM(input_tokens + output_tokens + COALESCE(cache_write_tokens, 0)), 0)
                       AS tokens,
                   COUNT(*) AS requests
            FROM llm_usage_log
            WHERE user_id = :userId
              AND model_purpose = :modelPurpose
              AND llm_provider_id IN (:providerIds)
              AND resource = 'LLM'
              AND created_at >= :from AND created_at < :to
            """, nativeQuery = true)
    UsageSumProjection sumByLlmPurpose(@Param("userId") UUID userId,
                                       @Param("modelPurpose") String modelPurpose,
                                       @Param("providerIds") Collection<UUID> providerIds,
                                       @Param("from") LocalDateTime from,
                                       @Param("to") LocalDateTime to);

    /** Journal tail of one connector tool over {@code [from, to)}. */
    @Query(value = """
            SELECT COALESCE(SUM(points), 0) AS points,
                   COALESCE(SUM(input_tokens + output_tokens + COALESCE(cache_write_tokens, 0)), 0)
                       AS tokens,
                   COUNT(*) AS requests
            FROM llm_usage_log
            WHERE user_id = :userId
              AND resource = 'TOOL'
              AND connector_code = :connectorCode
              AND tool_name = :toolName
              AND created_at >= :from AND created_at < :to
            """, nativeQuery = true)
    UsageSumProjection sumByTool(@Param("userId") UUID userId,
                                 @Param("connectorCode") String connectorCode,
                                 @Param("toolName") String toolName,
                                 @Param("from") LocalDateTime from,
                                 @Param("to") LocalDateTime to);

    /**
     * Journal tail of several providers in one grouped query — the usage view's batch. The bounds are
     * half-open, like the single-scope tail; {@code providerIds} must be non-empty.
     */
    @Query("""
            SELECT u.llmProviderId AS providerId,
                   COALESCE(SUM(u.points), 0) AS points,
                   COALESCE(SUM(u.inputTokens + u.outputTokens + COALESCE(u.cacheWriteTokens, 0)), 0)
                       AS tokens,
                   COUNT(u) AS requests
            FROM LlmUsageLog u
            WHERE u.userId = :userId
              AND u.llmProviderId IN :providerIds
              AND u.resource = :resource
              AND u.createdAt >= :from AND u.createdAt < :to
            GROUP BY u.llmProviderId
            """)
    List<ProviderUsageSumProjection> sumByProviders(@Param("userId") UUID userId,
                                                    @Param("providerIds") Collection<UUID> providerIds,
                                                    @Param("resource") UsageResource resource,
                                                    @Param("from") LocalDateTime from,
                                                    @Param("to") LocalDateTime to);

    /**
     * Token spend of the given runs. A page of the runs listing is enriched with one call of this
     * rather than a correlated aggregate per row — and it has to be a separate query anyway: the
     * listing selects the trigger's JSONB payload, and Postgres has no equality operator for
     * {@code jsonb}, so that projection cannot carry a GROUP BY.
     */
    @Query("""
            SELECT u.runId AS runId,
                   COALESCE(SUM(u.inputTokens), 0) AS inputTokens,
                   COALESCE(SUM(u.outputTokens), 0) AS outputTokens,
                   COALESCE(SUM(u.cacheReadTokens), 0) AS cacheReadTokens,
                   COALESCE(SUM(u.cacheWriteTokens), 0) AS cacheWriteTokens,
                   COUNT(u) AS calls
            FROM LlmUsageLog u
            WHERE u.runId IN :runIds
            GROUP BY u.runId
            """)
    List<RunUsageProjection> sumByRunIds(@Param("runIds") Collection<UUID> runIds);

    Optional<LlmUsageLog> findByCallId(String callId);

    /** Per-turn spend: a turn carries the id of the LLM call that produced it. */
    List<LlmUsageLog> findByCallIdIn(Collection<String> callIds);
}
