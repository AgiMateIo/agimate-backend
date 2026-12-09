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
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The start of a user's current window of one kind: the window is {@code [openedAt, openedAt +
 * duration)} — at the reset moment it is already closed. It is stored rather than derived because a
 * reset has one moment to move, and every slice of the window must be zeroed with it.
 */
@Entity
@Table(name = "usage_windows", uniqueConstraints = @UniqueConstraint(
        name = "uq_usage_windows_key", columnNames = {"user_id", "window_kind"}))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageWindow extends BaseEntity {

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

    @Column(name = "opened_at", nullable = false)
    private LocalDateTime openedAt;
}
