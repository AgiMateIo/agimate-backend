package ru.agimate.controlapi.database.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import ru.agimate.common.persistence.BaseEntity;
import ru.agimate.controlapi.database.enums.ResetReason;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.util.UUID;

/**
 * One reset of a user's window. The row is the idempotency gate: {@code externalRef} names the
 * billing event, so a repeated call inserts nothing instead of shifting the window a second time.
 * A NULL reference means the reset came from inside the platform (support, administrator) and is
 * never deduplicated.
 */
@Entity
@Table(name = "usage_resets", uniqueConstraints = @UniqueConstraint(
        name = "uq_usage_resets_external_ref", columnNames = "external_ref"))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageReset extends BaseEntity {

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "window_kind", nullable = false, columnDefinition = "TEXT")
    private UsageWindowKind window;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, columnDefinition = "TEXT")
    private ResetReason reason;

    /** The billing payment id; the idempotency key of the reset. */
    @Column(name = "external_ref", columnDefinition = "TEXT")
    private String externalRef;

    /** Who issued the reset, for {@link ResetReason#SUPPORT} and {@link ResetReason#ADMIN}. */
    @Column(name = "actor_id")
    private UUID actorId;
}
