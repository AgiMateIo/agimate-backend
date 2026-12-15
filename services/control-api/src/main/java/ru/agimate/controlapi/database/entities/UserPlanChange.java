package ru.agimate.controlapi.database.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import ru.agimate.controlapi.database.enums.PlanChangeCause;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Append-only history of a user's plan changes. The partial unique index
 * {@code uq_user_plan_changes_user_id_gift} on {@code (user_id) WHERE cause = 'GIFT_GRANT'} is not
 * expressible in JPA and allows one gift per user ever, including after the gift expires.
 */
@Entity
@Table(name = "user_plan_changes")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserPlanChange {

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "changed_at", nullable = false)
    private LocalDateTime changedAt;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "from_plan_id", nullable = false)
    private UUID fromPlanId;

    @Column(name = "to_plan_id", nullable = false)
    private UUID toPlanId;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "cause", nullable = false, columnDefinition = "TEXT")
    private PlanChangeCause cause;
}
