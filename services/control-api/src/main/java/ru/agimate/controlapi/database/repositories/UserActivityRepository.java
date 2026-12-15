package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UserActivity;

import java.time.LocalDateTime;
import java.util.UUID;

@Repository
public interface UserActivityRepository extends JpaRepository<UserActivity, UUID> {

    /**
     * The per-user threshold used by both sweep statements: only a user without an assigned plan
     * falls back to the {@code free} plan's threshold — a plan with a {@code NULL} threshold never
     * freezes its users. One copy keeps suspension and restoration exact inverses.
     */
    String THRESHOLDS_CTE = """
            WITH thresholds AS (
                SELECT a.user_id,
                       CASE WHEN up.user_id IS NULL
                            THEN (SELECT inactivity_days FROM usage_plans WHERE code = 'free')
                            ELSE p.inactivity_days
                       END AS days
                  FROM user_activity a
                  LEFT JOIN user_usage_plans up ON up.user_id = a.user_id
                      AND (up.expires_at IS NULL OR up.expires_at > cast(:now AS timestamp))
                  LEFT JOIN usage_plans p ON p.id = up.plan_id
            )
            """;

    boolean existsByUserIdAndSuspendedAtIsNotNull(UUID userId);

    /**
     * One upsert per flush instead of a write on every request. The {@code WHERE} on the conflict
     * closes the race between replicas: a stale timestamp from another node must not overwrite a
     * fresher one. {@code >=} rather than {@code >} so an equal second still lifts the suspension.
     */
    @Modifying
    @Query(value = """
            INSERT INTO user_activity (user_id, last_active_at, created_at, updated_at)
            SELECT u.user_id, u.last_active_at, cast(:now AS timestamp), cast(:now AS timestamp)
              FROM unnest(cast(:ids AS uuid[]), cast(:times AS timestamp[])) AS u(user_id, last_active_at)
            ON CONFLICT (user_id) DO UPDATE
               SET last_active_at = EXCLUDED.last_active_at,
                   suspended_at = NULL,
                   updated_at = EXCLUDED.updated_at
             WHERE EXCLUDED.last_active_at >= user_activity.last_active_at
            """, nativeQuery = true)
    int touchAll(@Param("ids") UUID[] ids,
                 @Param("times") LocalDateTime[] times,
                 @Param("now") LocalDateTime now);

    /**
     * Freezes accounts silent for longer than their plan allows. Shares
     * {@link #THRESHOLDS_CTE} with {@link #restoreActive}.
     */
    @Modifying
    @Query(value = THRESHOLDS_CTE + """
            UPDATE user_activity a
               SET suspended_at = cast(:now AS timestamp), updated_at = cast(:now AS timestamp)
              FROM thresholds t
             WHERE a.user_id = t.user_id
               AND a.suspended_at IS NULL
               AND t.days IS NOT NULL
               AND a.last_active_at + make_interval(days => t.days) < cast(:now AS timestamp)
            """, nativeQuery = true)
    int suspendInactive(@Param("now") LocalDateTime now);

    /**
     * Lifts a freeze that no longer applies — activity arrived, the threshold grew, or the plan was
     * changed to one without a threshold. The sweep is the only authority here; the activity upsert
     * merely makes the lift happen sooner.
     */
    @Modifying
    @Query(value = THRESHOLDS_CTE + """
            UPDATE user_activity a
               SET suspended_at = NULL, updated_at = cast(:now AS timestamp)
              FROM thresholds t
             WHERE a.user_id = t.user_id
               AND a.suspended_at IS NOT NULL
               AND (t.days IS NULL
                    OR a.last_active_at + make_interval(days => t.days) >= cast(:now AS timestamp))
            """, nativeQuery = true)
    int restoreActive(@Param("now") LocalDateTime now);
}
