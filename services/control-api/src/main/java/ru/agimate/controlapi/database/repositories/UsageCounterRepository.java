package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UsageCounter;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.projections.PlanUsageRowProjection;
import ru.agimate.controlapi.database.projections.ProviderUsageSumProjection;
import ru.agimate.controlapi.database.projections.UsageSumProjection;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface UsageCounterRepository extends JpaRepository<UsageCounter, UUID> {

    /**
     * Adds one report to its bucket: inserts the first row or accumulates into the existing one.
     * The conflict target is the named {@code uq_usage_counters_key} ({@code UNIQUE NULLS NOT
     * DISTINCT}), which JPA cannot express as a {@code @Table} constraint. Enums arrive as names.
     * The payer is set on insert only: one payer per key from this release on, because provider
     * ownership never changes. Buckets written before the migration keep {@code USER} — a
     * {@code PLATFORM} charge that lands in one of them does not flip it.
     */
    @Modifying
    @Query(value = """
            INSERT INTO usage_counters
                (provider_id, resource, model_purpose, connector_code, tool_name, user_id,
                 bucket_start, points, tokens, requests, payer)
            VALUES (:providerId, :resource, :modelPurpose, :connectorCode, :toolName, :userId,
                    :bucketStart, :points, :tokens, :requests, :payer)
            ON CONFLICT ON CONSTRAINT uq_usage_counters_key DO UPDATE SET
                points = usage_counters.points + EXCLUDED.points,
                tokens = usage_counters.tokens + EXCLUDED.tokens,
                requests = usage_counters.requests + EXCLUDED.requests,
                updated_at = CURRENT_TIMESTAMP
            """, nativeQuery = true)
    void increment(@Param("providerId") UUID providerId,
                   @Param("resource") String resource,
                   @Param("modelPurpose") String modelPurpose,
                   @Param("connectorCode") String connectorCode,
                   @Param("toolName") String toolName,
                   @Param("userId") UUID userId,
                   @Param("bucketStart") LocalDateTime bucketStart,
                   @Param("points") BigDecimal points,
                   @Param("tokens") long tokens,
                   @Param("requests") int requests,
                   @Param("payer") String payer);

    /** Whole-provider spend; {@code from}/{@code to} are inclusive bucket starts. */
    @Query(value = """
            SELECT COALESCE(SUM(points), 0) AS points,
                   COALESCE(SUM(tokens), 0) AS tokens,
                   COALESCE(SUM(requests), 0) AS requests
            FROM usage_counters
            WHERE user_id = :userId
              AND provider_id = :providerId
              AND resource = 'LLM'
              AND bucket_start BETWEEN :from AND :to
            """, nativeQuery = true)
    UsageSumProjection sumByProvider(@Param("userId") UUID userId,
                                     @Param("providerId") UUID providerId,
                                     @Param("from") LocalDateTime from,
                                     @Param("to") LocalDateTime to);

    /**
     * Platform spend for one model purpose across its enabled providers; {@code providerIds} must be
     * non-empty — a native {@code IN (:providerIds)} renders {@code IN ()} otherwise.
     */
    @Query(value = """
            SELECT COALESCE(SUM(points), 0) AS points,
                   COALESCE(SUM(tokens), 0) AS tokens,
                   COALESCE(SUM(requests), 0) AS requests
            FROM usage_counters
            WHERE user_id = :userId
              AND model_purpose = :modelPurpose
              AND provider_id IN (:providerIds)
              AND resource = 'LLM'
              AND bucket_start BETWEEN :from AND :to
            """, nativeQuery = true)
    UsageSumProjection sumByLlmPurpose(@Param("userId") UUID userId,
                                       @Param("modelPurpose") String modelPurpose,
                                       @Param("providerIds") Collection<UUID> providerIds,
                                       @Param("from") LocalDateTime from,
                                       @Param("to") LocalDateTime to);

    /** Spend of one connector tool. */
    @Query(value = """
            SELECT COALESCE(SUM(points), 0) AS points,
                   COALESCE(SUM(tokens), 0) AS tokens,
                   COALESCE(SUM(requests), 0) AS requests
            FROM usage_counters
            WHERE user_id = :userId
              AND resource = 'TOOL'
              AND connector_code = :connectorCode
              AND tool_name = :toolName
              AND bucket_start BETWEEN :from AND :to
            """, nativeQuery = true)
    UsageSumProjection sumByTool(@Param("userId") UUID userId,
                                 @Param("connectorCode") String connectorCode,
                                 @Param("toolName") String toolName,
                                 @Param("from") LocalDateTime from,
                                 @Param("to") LocalDateTime to);

    /**
     * Provider-scoped totals of several providers in one grouped query — the usage view's batch.
     * {@code providerIds} must be non-empty. JPQL, unlike the native single-scope sums, so the
     * projection aliases map onto {@link ProviderUsageSumProjection} regardless of the database.
     */
    @Query("""
            SELECT c.providerId AS providerId,
                   COALESCE(SUM(c.points), 0) AS points,
                   COALESCE(SUM(c.tokens), 0) AS tokens,
                   COALESCE(SUM(c.requests), 0) AS requests
            FROM UsageCounter c
            WHERE c.userId = :userId
              AND c.providerId IN :providerIds
              AND c.resource = :resource
              AND c.bucketStart BETWEEN :from AND :to
            GROUP BY c.providerId
            """)
    List<ProviderUsageSumProjection> sumByProviders(@Param("userId") UUID userId,
                                                    @Param("providerIds") Collection<UUID> providerIds,
                                                    @Param("resource") UsageResource resource,
                                                    @Param("from") LocalDateTime from,
                                                    @Param("to") LocalDateTime to);

    /**
     * Plan spend of every slice over the week window's whole buckets, with the five-hour window
     * offered as a {@code FILTER}: the windows are nested, so one query gives both sums. The aliases
     * are quoted because PostgreSQL folds unquoted ones to lower case and the interface projection
     * would then find no property and silently return {@code null} — neither the compiler nor a
     * mock test catches that.
     */
    @Query(value = """
            SELECT resource, model_purpose, connector_code, tool_name,
                   COALESCE(SUM(points)   FILTER (WHERE bucket_start >= :firstFull5h), 0) AS "points5h",
                   COALESCE(SUM(requests) FILTER (WHERE bucket_start >= :firstFull5h), 0) AS "calls5h",
                   COALESCE(SUM(points), 0)   AS "pointsWeek",
                   COALESCE(SUM(requests), 0) AS "callsWeek"
            FROM usage_counters
            WHERE user_id = :userId
              AND payer = 'PLATFORM'
              AND bucket_start BETWEEN :fromWeek AND :currentBucket
            GROUP BY resource, model_purpose, connector_code, tool_name
            """, nativeQuery = true)
    List<PlanUsageRowProjection> planRows(@Param("userId") UUID userId,
                                          @Param("fromWeek") LocalDateTime fromWeek,
                                          @Param("currentBucket") LocalDateTime currentBucket,
                                          @Param("firstFull5h") LocalDateTime firstFull5h);

    /** Counter buckets of one span — the counter side of the drift check. */
    List<UsageCounter> findByBucketStartGreaterThanEqualAndBucketStartLessThan(
            LocalDateTime from, LocalDateTime to);

    /**
     * Removes up to {@code batch} buckets older than {@code cutoff}, oldest first. The id subquery
     * keeps a long-retained table from being swept in one unbounded statement.
     */
    @Modifying
    @Query(value = """
            DELETE FROM usage_counters
            WHERE id IN (
                SELECT id FROM usage_counters
                WHERE bucket_start < :cutoff
                ORDER BY bucket_start
                LIMIT :batch
            )
            """, nativeQuery = true)
    int deleteOldBuckets(@Param("cutoff") LocalDateTime cutoff, @Param("batch") int batch);
}
