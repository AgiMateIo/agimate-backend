package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.entities.UsageLog;
import ru.agimate.controlapi.database.projections.BreakdownRow;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Reporting reads of the journal, grouped for the usage breakdown. One method per grouping rather
 * than a column whitelist: the grouping column is static SQL, so nothing user-supplied ever reaches
 * the query text. The {@code key} tie-break keeps groups with equal points in a stable order between
 * requests.
 */
@Repository
public interface UsageQueryRepository extends JpaRepository<UsageLog, UUID> {

    /**
     * Both resources of one agent are summed together — an agent's spend is one number regardless of
     * whether it went to the model or to a connector tool.
     */
    @Query(value = """
            SELECT agent_id::text AS key,
                   COALESCE(SUM(points), 0) AS points,
                   -- cache_read_tokens stays out: a cache hit is nearly free, and the tokens metric
                   -- of the meter excludes it too, so the report must match the quota it explains.
                   COALESCE(SUM(input_tokens + output_tokens + COALESCE(cache_write_tokens, 0)), 0)
                       AS tokens,
                   COUNT(*) AS calls
            FROM usage_log
            WHERE user_id = :userId
              AND agent_id IS NOT NULL
              AND created_at >= :from
            GROUP BY agent_id
            ORDER BY points DESC, key
            """, nativeQuery = true)
    List<BreakdownRow> byAgent(@Param("userId") UUID userId, @Param("from") LocalDateTime from);

    /** LLM rows only: a model cut over TOOL rows would be one meaningless bucket of null models. */
    @Query(value = """
            SELECT model AS key,
                   COALESCE(SUM(points), 0) AS points,
                   -- cache_read_tokens stays out: a cache hit is nearly free, and the tokens metric
                   -- of the meter excludes it too, so the report must match the quota it explains.
                   COALESCE(SUM(input_tokens + output_tokens + COALESCE(cache_write_tokens, 0)), 0)
                       AS tokens,
                   COUNT(*) AS calls
            FROM usage_log
            WHERE user_id = :userId
              AND resource = 'LLM'
              AND model IS NOT NULL
              AND created_at >= :from
            GROUP BY model
            ORDER BY points DESC, key
            """, nativeQuery = true)
    List<BreakdownRow> byModel(@Param("userId") UUID userId, @Param("from") LocalDateTime from);

    /** TOOL rows only: a tool call has no model, and its connection is what the cut is about. */
    @Query(value = """
            SELECT connection_id::text AS key,
                   COALESCE(SUM(points), 0) AS points,
                   -- cache_read_tokens stays out: a cache hit is nearly free, and the tokens metric
                   -- of the meter excludes it too, so the report must match the quota it explains.
                   COALESCE(SUM(input_tokens + output_tokens + COALESCE(cache_write_tokens, 0)), 0)
                       AS tokens,
                   COUNT(*) AS calls
            FROM usage_log
            WHERE user_id = :userId
              AND resource = 'TOOL'
              AND connection_id IS NOT NULL
              AND created_at >= :from
            GROUP BY connection_id
            ORDER BY points DESC, key
            """, nativeQuery = true)
    List<BreakdownRow> byConnection(@Param("userId") UUID userId, @Param("from") LocalDateTime from);

    /**
     * Successful billable tool calls with no journal row — the crash-after-the-tool-was-paid case.
     * {@code finish_at} is set on every terminal outcome, so only a call that actually ran is
     * chargeable: an errored row and an ABAC-refused row ({@code access_effect = 'DENY'}) are
     * excluded. A null effect is kept because historical successful rows predate the column.
     * Only tools with a positive tariff are considered: a free or untariffed call never gets a
     * journal row, so it would be returned on every run and, being older, could starve a crashed
     * billable call out of the window. The prefix is a parameter rather than a literal so the
     * journal key has one definition, {@link ru.agimate.controlapi.service.usage.UsageCallIds#TOOL_PREFIX}.
     * Oldest first: those are the closest to falling out of the recovery window for good.
     */
    @Query(value = """
            SELECT t.* FROM tool_call_logs t
            WHERE t.finish_at IS NOT NULL
              AND t.finish_at >= :from
              AND t.error IS NULL
              AND (t.access_effect IS NULL OR t.access_effect = 'ALLOW')
              AND EXISTS (SELECT 1 FROM tool_tariffs tt
                          WHERE tt.connector_code = t.connector_code
                            AND tt.tool_name = t.name
                            AND tt.points_per_call > 0)
              AND NOT EXISTS (SELECT 1 FROM usage_log u WHERE u.call_id = :toolPrefix || t.id::text)
            ORDER BY t.finish_at
            LIMIT :limit
            """, nativeQuery = true)
    List<ToolCallLog> findUnchargedToolCalls(@Param("from") LocalDateTime from,
                                             @Param("toolPrefix") String toolPrefix,
                                             @Param("limit") int limit);

    /**
     * Journal rows of a time span, half-open, for the counter drift check: the reporter groups them
     * by {@link ru.agimate.controlapi.service.usage.UsageBucket} in Java, so the drift comparison uses
     * the very bucketing the meter writes with instead of a second SQL definition of it.
     */
    List<UsageLog> findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(LocalDateTime from,
                                                                       LocalDateTime to);
}
