package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.entities.UsageLog;
import ru.agimate.controlapi.database.projections.BreakdownRow;
import ru.agimate.controlapi.database.projections.PlanPurposeSpendRow;
import ru.agimate.controlapi.database.projections.PlanToolSpendRow;
import ru.agimate.controlapi.database.projections.PlanUserPeakRow;
import ru.agimate.controlapi.database.projections.PlanUserSpendRow;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Reporting reads of the journal, grouped for the usage breakdown. One method per grouping rather
 * than a column whitelist: the grouping column is static SQL, so nothing user-supplied ever reaches
 * the query text. The {@code key} tie-break keeps groups with equal points in a stable order between
 * requests.
 *
 * <p>The tokens column leaves cache reads out — a cache hit is nearly free — and the balance's tokens
 * metric does the same, so the report and the balance agree. No SQL line comments in these texts:
 * Spring Data's quotation scanner does not skip them, and an apostrophe inside one fails the
 * bootstrap.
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
     * One row per user with any journal row in the period: platform and BYOK points and calls side
     * by side, attributed to the user's current plan, with the system plan standing in for a user
     * without an assignment.
     */
    @Query(value = """
            SELECT COALESCE(p.plan_id, :freePlanId) AS "planId",
                   l.user_id AS "userId",
                   COALESCE(SUM(CASE WHEN l.payer = 'PLATFORM' THEN COALESCE(l.points, 0)
                                     ELSE 0 END), 0) AS "platformPoints",
                   COUNT(*) FILTER (WHERE l.payer = 'PLATFORM') AS "platformCalls",
                   COALESCE(SUM(CASE WHEN l.payer = 'USER' THEN COALESCE(l.points, 0)
                                     ELSE 0 END), 0) AS "byokPoints",
                   COUNT(*) FILTER (WHERE l.payer = 'USER') AS "byokCalls"
              FROM usage_log l
              LEFT JOIN user_usage_plans p ON p.user_id = l.user_id
             WHERE l.created_at >= :from
               AND l.created_at < :to
             GROUP BY 1, 2
            """, nativeQuery = true)
    List<PlanUserSpendRow> planUserSpend(@Param("from") LocalDateTime from,
                                         @Param("to") LocalDateTime to,
                                         @Param("freePlanId") UUID freePlanId);

    /**
     * Platform LLM spend cut by the model purpose, attributed to the user's current plan with the
     * system plan standing in for an unassigned user.
     */
    @Query(value = """
            SELECT COALESCE(p.plan_id, :freePlanId) AS "planId",
                   l.model_purpose AS "modelPurpose",
                   COALESCE(SUM(COALESCE(l.points, 0)), 0) AS "points",
                   COUNT(*) AS "calls"
              FROM usage_log l
              LEFT JOIN user_usage_plans p ON p.user_id = l.user_id
             WHERE l.created_at >= :from
               AND l.created_at < :to
               AND l.resource = 'LLM'
               AND l.payer = 'PLATFORM'
             GROUP BY 1, 2
            ORDER BY 3 DESC, 2 NULLS LAST
            """, nativeQuery = true)
    List<PlanPurposeSpendRow> planPurposeSpend(@Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to,
                                               @Param("freePlanId") UUID freePlanId);

    /**
     * Platform tool spend cut by connector and tool, attributed to the user's current plan with the
     * system plan standing in for an unassigned user.
     */
    @Query(value = """
            SELECT COALESCE(p.plan_id, :freePlanId) AS "planId",
                   l.connector_code AS "connectorCode",
                   l.tool_name AS "toolName",
                   COALESCE(SUM(COALESCE(l.points, 0)), 0) AS "points",
                   COUNT(*) AS "calls"
              FROM usage_log l
              LEFT JOIN user_usage_plans p ON p.user_id = l.user_id
             WHERE l.created_at >= :from
               AND l.created_at < :to
               AND l.resource = 'TOOL'
               AND l.payer = 'PLATFORM'
             GROUP BY 1, 2, 3
            ORDER BY 4 DESC, 2, 3
            """, nativeQuery = true)
    List<PlanToolSpendRow> planToolSpend(@Param("from") LocalDateTime from,
                                         @Param("to") LocalDateTime to,
                                         @Param("freePlanId") UUID freePlanId);

    /**
     * Sliding peak spend of every user active in the period on one plan: the largest sum of points
     * in any 5-hour or 7-day interval whose end falls inside the period. Hourly buckets keep the
     * window functions linear; a peak not aligned to an hour is underestimated by part of an hour.
     * {@code scanFrom} lies a week before {@code from}, so a window that started before the period
     * still sees its rows.
     */
    @Query(value = """
            WITH scoped AS (
                SELECT l.user_id AS user_id,
                       date_trunc('hour', l.created_at) AS hit_hour,
                       SUM(COALESCE(l.points, 0)) AS points
                  FROM usage_log l
                  LEFT JOIN user_usage_plans p ON p.user_id = l.user_id
                 WHERE COALESCE(p.plan_id, :freePlanId) = :planId
                   AND l.payer = 'PLATFORM'
                   AND l.created_at >= :scanFrom
                   AND l.created_at < :to
                 GROUP BY l.user_id, date_trunc('hour', l.created_at)
            ),
            windowed AS (
                SELECT user_id, hit_hour,
                       SUM(points) OVER (PARTITION BY user_id ORDER BY hit_hour
                           RANGE BETWEEN INTERVAL '4 hours' PRECEDING AND CURRENT ROW) AS peak5h,
                       SUM(points) OVER (PARTITION BY user_id ORDER BY hit_hour
                           RANGE BETWEEN INTERVAL '167 hours' PRECEDING AND CURRENT ROW) AS peak_week
                  FROM scoped
            ),
            peaks AS (
                SELECT user_id,
                       MAX(CASE WHEN hit_hour >= date_trunc('hour', CAST(:from AS timestamp))
                                THEN peak5h END) AS peak5h,
                       MAX(CASE WHEN hit_hour >= date_trunc('hour', CAST(:from AS timestamp))
                                THEN peak_week END) AS peak_week
                  FROM windowed
                 GROUP BY user_id
            ),
            totals AS (
                SELECT l.user_id AS user_id,
                       SUM(COALESCE(l.points, 0)) AS points,
                       COUNT(*) AS calls
                  FROM usage_log l
                  LEFT JOIN user_usage_plans p ON p.user_id = l.user_id
                 WHERE COALESCE(p.plan_id, :freePlanId) = :planId
                   AND l.payer = 'PLATFORM'
                   AND l.created_at >= :from
                   AND l.created_at < :to
                 GROUP BY l.user_id
            )
            SELECT t.user_id AS "userId",
                   COALESCE(pk.peak5h, 0) AS "peak5h",
                   COALESCE(pk.peak_week, 0) AS "peakWeek",
                   COALESCE(t.points, 0) AS "points",
                   COALESCE(t.calls, 0) AS "calls"
              FROM totals t
              LEFT JOIN peaks pk ON pk.user_id = t.user_id
             ORDER BY "peak5h" DESC, t.user_id
            """, nativeQuery = true)
    List<PlanUserPeakRow> planUserPeaks(@Param("planId") UUID planId,
                                        @Param("freePlanId") UUID freePlanId,
                                        @Param("from") LocalDateTime from,
                                        @Param("scanFrom") LocalDateTime scanFrom,
                                        @Param("to") LocalDateTime to);
}
