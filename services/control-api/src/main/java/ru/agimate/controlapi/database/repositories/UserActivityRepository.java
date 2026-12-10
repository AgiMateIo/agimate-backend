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
}
