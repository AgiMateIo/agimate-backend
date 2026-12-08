package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UsageBalance;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.projections.ProviderUsageSumProjection;
import ru.agimate.controlapi.database.projections.UsageDriftRowProjection;
import ru.agimate.controlapi.database.projections.UsageSumProjection;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface UsageBalanceRepository extends JpaRepository<UsageBalance, UUID> {

    /**
     * Adds one charge to a slice of one window: inserts the row or accumulates into it. The conflict
     * target is the named {@code uq_usage_balances_key} ({@code UNIQUE NULLS NOT DISTINCT}), which
     * JPA cannot express as a {@code @Table} constraint. The timestamps come from the caller's
     * clock, so the balance and the window anchor agree on one instant.
     *
     * @return 1 — the row was inserted or updated
     */
    default int upsert(UUID userId, UsageWindowKind window, UsagePayer payer, UUID providerId,
                       UsageResource resource, String modelPurpose, String connectorCode,
                       String toolName, BigDecimal points, long tokens, int requests,
                       LocalDateTime now) {
        return upsert(userId, window.name(), payer.name(), providerId, resource.name(), modelPurpose,
                connectorCode, toolName, points, tokens, requests, now);
    }

    /**
     * The native overload takes enum names: Hibernate has no column to infer an enum parameter's
     * type from in native SQL and binds a bare enum as its ordinal, which would store "1" instead of
     * "WEEK". The upsert has to be native because of {@code ON CONFLICT}.
     */
    @Modifying
    @Query(value = """
            INSERT INTO usage_balances
                (user_id, window_kind, payer, provider_id, resource, model_purpose, connector_code,
                 tool_name, points, tokens, requests, created_at, updated_at)
            VALUES (:userId, :window, :payer, :providerId, :resource, :modelPurpose, :connectorCode,
                    :toolName, :points, :tokens, :requests, :now, :now)
            ON CONFLICT ON CONSTRAINT uq_usage_balances_key DO UPDATE SET
                points = usage_balances.points + EXCLUDED.points,
                tokens = usage_balances.tokens + EXCLUDED.tokens,
                requests = usage_balances.requests + EXCLUDED.requests,
                updated_at = :now
            """, nativeQuery = true)
    int upsert(@Param("userId") UUID userId,
               @Param("window") String window,
               @Param("payer") String payer,
               @Param("providerId") UUID providerId,
               @Param("resource") String resource,
               @Param("modelPurpose") String modelPurpose,
               @Param("connectorCode") String connectorCode,
               @Param("toolName") String toolName,
               @Param("points") BigDecimal points,
               @Param("tokens") long tokens,
               @Param("requests") int requests,
               @Param("now") LocalDateTime now);

    List<UsageBalance> findByUserIdAndPayerOrderByWindow(UUID userId, UsagePayer payer);

    /**
     * One row per recently updated balance, with the journal summed over the same slice and the
     * same window. The join is the meter's slice key plus the raw window anchor; doing it in one
     * statement keeps the drift scan to one snapshot, and the result is bounded by the number of
     * balance rows rather than by the journal size.
     */
    @Query(value = """
            SELECT b.id AS "id",
                   b.user_id AS "userId",
                   b.window_kind AS "windowKind",
                   b.resource AS "resource",
                   b.points AS "points",
                   b.tokens AS "tokens",
                   b.connector_code AS "connectorCode",
                   b.tool_name AS "toolName",
                   COALESCE(SUM(l.points), 0) AS "journalPoints",
                   COALESCE(SUM(l.input_tokens + l.output_tokens
                                + COALESCE(l.cache_write_tokens, 0)), 0) AS "journalTokens"
              FROM usage_balances b
              JOIN usage_windows w
                ON w.user_id = b.user_id
               AND w.window_kind = b.window_kind
              LEFT JOIN usage_log l
                ON l.user_id = b.user_id
               AND l.payer = b.payer
               AND l.provider_id IS NOT DISTINCT FROM b.provider_id
               AND l.resource = b.resource
               AND l.model_purpose IS NOT DISTINCT FROM b.model_purpose
               AND l.connector_code IS NOT DISTINCT FROM b.connector_code
               AND l.tool_name IS NOT DISTINCT FROM b.tool_name
               AND l.created_at >= w.opened_at
             WHERE b.updated_at >= :from
             GROUP BY b.id
            """, nativeQuery = true)
    List<UsageDriftRowProjection> findDriftRows(@Param("from") LocalDateTime from);

    /**
     * One provider's wallet inside a window. The rows are already window-scoped, so the sum needs no
     * time bound. JPQL rather than native: the enum parameter is typed by the entity property.
     */
    @Query("""
            SELECT COALESCE(SUM(b.points), 0) AS points,
                   COALESCE(SUM(b.tokens), 0) AS tokens,
                   COALESCE(SUM(b.requests), 0) AS requests
            FROM UsageBalance b
            WHERE b.userId = :userId
              AND b.providerId = :providerId
              AND b.window = :window
            """)
    UsageSumProjection sumByProvider(@Param("userId") UUID userId,
                                     @Param("providerId") UUID providerId,
                                     @Param("window") UsageWindowKind window);

    /** Provider-scoped totals of several providers in one grouped query; {@code providerIds} must be non-empty. */
    @Query("""
            SELECT b.providerId AS providerId,
                   COALESCE(SUM(b.points), 0) AS points,
                   COALESCE(SUM(b.tokens), 0) AS tokens,
                   COALESCE(SUM(b.requests), 0) AS requests
            FROM UsageBalance b
            WHERE b.userId = :userId
              AND b.providerId IN :providerIds
              AND b.window = :window
            GROUP BY b.providerId
            """)
    List<ProviderUsageSumProjection> sumByProviders(@Param("userId") UUID userId,
                                                    @Param("providerIds") Collection<UUID> providerIds,
                                                    @Param("window") UsageWindowKind window);

    /**
     * Zeroes every slice of one window — the counter half of a reset. The anchor moves in
     * {@link UsageWindowRepository} within the same transaction.
     */
    @Modifying
    @Query("""
            UPDATE UsageBalance b
               SET b.points = 0, b.tokens = 0, b.requests = 0, b.updatedAt = :now
             WHERE b.userId = :userId AND b.window = :window
            """)
    int zero(@Param("userId") UUID userId,
             @Param("window") UsageWindowKind window,
             @Param("now") LocalDateTime now);
}
