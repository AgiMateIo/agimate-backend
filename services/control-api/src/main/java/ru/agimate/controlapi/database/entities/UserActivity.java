package ru.agimate.controlapi.database.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import ru.agimate.common.persistence.BaseEntity;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The last authorized call of a user and whether the inactivity sweep has frozen the account.
 * {@code user_id} carries no foreign key: {@code users} lives in the user-api database.
 */
@Entity
@Table(name = "user_activity")
@Getter
@Setter
public class UserActivity extends BaseEntity {

    @Id
    @Column(name = "user_id", updatable = false, nullable = false)
    private UUID userId;

    @Column(name = "last_active_at", nullable = false)
    private LocalDateTime lastActiveAt;

    @Column(name = "suspended_at")
    private LocalDateTime suspendedAt;
}
