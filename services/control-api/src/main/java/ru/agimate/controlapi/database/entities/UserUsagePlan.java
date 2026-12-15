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
import ru.agimate.controlapi.database.enums.PlanSource;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The plan explicitly assigned to a user; a user without a row is on the system {@code free} plan.
 * The table keeps no {@code created_at}/{@code updated_at}, so it does not extend
 * {@link ru.agimate.common.persistence.BaseEntity}.
 */
@Entity
@Table(name = "user_usage_plans")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserUsagePlan {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "plan_id", nullable = false)
    private UUID planId;

    @Column(name = "assigned_at", nullable = false)
    private LocalDateTime assignedAt;

    @Column(name = "assigned_by")
    private UUID assignedBy;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, columnDefinition = "TEXT")
    @Builder.Default
    private PlanSource source = PlanSource.ADMIN;
}
