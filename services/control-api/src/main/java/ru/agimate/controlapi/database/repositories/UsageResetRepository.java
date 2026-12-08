package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UsageReset;
import ru.agimate.controlapi.database.enums.ResetReason;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UsageResetRepository extends JpaRepository<UsageReset, UUID> {

    /**
     * Journal insert of a reset; it runs before the anchor moves, so a repeated billing call hits
     * {@code uq_usage_resets_external_ref} and must not shift the window again.
     *
     * @return 1 — a new reset, 0 — the external reference was already recorded
     */
    default int insert(UUID userId, UsageWindowKind window, ResetReason reason, String externalRef,
                       UUID actorId, LocalDateTime now) {
        return insert(userId, window.name(), reason.name(), externalRef, actorId, now);
    }

    /**
     * The native overload takes enum names: a bare enum parameter has no column to infer its type
     * from in native SQL and Hibernate binds its ordinal.
     */
    @Modifying
    @Query(value = """
            INSERT INTO usage_resets
                (user_id, window_kind, reason, external_ref, actor_id, created_at, updated_at)
            VALUES (:userId, :window, :reason, :externalRef, :actorId, :now, :now)
            ON CONFLICT (external_ref) DO NOTHING
            """, nativeQuery = true)
    int insert(@Param("userId") UUID userId,
               @Param("window") String window,
               @Param("reason") String reason,
               @Param("externalRef") String externalRef,
               @Param("actorId") UUID actorId,
               @Param("now") LocalDateTime now);

    Optional<UsageReset> findByExternalRef(String externalRef);
}
