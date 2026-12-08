package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UsageWindow;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UsageWindowRepository extends JpaRepository<UsageWindow, UUID> {

    /**
     * Opens the anchor at the first charge. {@code ON CONFLICT DO NOTHING} is the gate of two
     * concurrent first charges: the loser blocks on {@code uq_usage_windows_key} and inserts nothing
     * instead of failing. {@code openedAt} is the instant of the charge, not of the write, so a
     * recovered call falls into the window it happened in.
     *
     * @return 1 — the anchor was created, 0 — it already existed
     */
    default int insertIfMissing(UUID userId, UsageWindowKind window, LocalDateTime openedAt) {
        return insertIfMissing(userId, window.name(), openedAt);
    }

    /**
     * The native overload takes the enum name: a bare enum parameter has no column to infer its type
     * from in native SQL and Hibernate binds its ordinal.
     */
    @Modifying
    @Query(value = """
            INSERT INTO usage_windows (user_id, window_kind, opened_at)
            VALUES (:userId, :window, :openedAt)
            ON CONFLICT (user_id, window_kind) DO NOTHING
            """, nativeQuery = true)
    int insertIfMissing(@Param("userId") UUID userId,
                        @Param("window") String window,
                        @Param("openedAt") LocalDateTime openedAt);

    /**
     * Moves the anchor of an expired window to the charge's own instant, but never earlier than the
     * end of the old window: a charge that opened a window must fall inside it, and a charge that
     * happened before the reset must stay outside the new one. The row is the serialization point:
     * two charges at the expiry block on it, the second sees the moved anchor and does not zero the
     * first one's spend.
     *
     * @return 1 — the window had expired and is now open, 0 — it is still running
     */
    default int shiftIfExpired(UUID userId, UsageWindowKind window, LocalDateTime openedAt,
                               LocalDateTime now, LocalDateTime expiresBefore) {
        return shiftIfExpired(userId, window.name(), openedAt, now, expiresBefore,
                window.duration().toSeconds());
    }

    /**
     * The native overload takes the enum name and the duration: a bare enum parameter has no column
     * to infer its type from in native SQL and Hibernate binds its ordinal.
     */
    @Modifying
    @Query(value = """
            UPDATE usage_windows
               SET opened_at = GREATEST(:openedAt, opened_at + make_interval(secs => :seconds)),
                   updated_at = :now
             WHERE user_id = :userId
               AND window_kind = :window
               AND opened_at <= :expiresBefore
            """, nativeQuery = true)
    int shiftIfExpired(@Param("userId") UUID userId,
                       @Param("window") String window,
                       @Param("openedAt") LocalDateTime openedAt,
                       @Param("now") LocalDateTime now,
                       @Param("expiresBefore") LocalDateTime expiresBefore,
                       @Param("seconds") long seconds);

    /** Forced shift of a reset (purchase, support, plan upgrade); the condition is dropped on purpose. */
    @Modifying
    @Query("""
            UPDATE UsageWindow w
               SET w.openedAt = :now, w.updatedAt = :now
             WHERE w.userId = :userId AND w.window = :window
            """)
    int shift(@Param("userId") UUID userId,
              @Param("window") UsageWindowKind window,
              @Param("now") LocalDateTime now);

    /** Empty when the user has not spent in the window yet — the same as an expired window. */
    @Query("SELECT w.openedAt FROM UsageWindow w WHERE w.userId = :userId AND w.window = :window")
    Optional<LocalDateTime> findOpenedAt(@Param("userId") UUID userId,
                                         @Param("window") UsageWindowKind window);

    List<UsageWindow> findByUserId(UUID userId);

    /** Raw anchors of several users in one read for the drift check. */
    List<UsageWindow> findByUserIdIn(Collection<UUID> userIds);
}
