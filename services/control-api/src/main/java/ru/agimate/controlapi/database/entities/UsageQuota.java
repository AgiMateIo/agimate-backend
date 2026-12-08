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

import java.util.UUID;

/**
 * A ceiling on one platform provider's wallet, per anchored window. One active quota per provider and
 * window is kept by {@code uq_usage_quotas_key}. Resource limits are the plan's caps, not a quota
 * (see {@code docs/decisions/usage-plans.md}).
 */
@Entity
@Table(name = "usage_quotas", uniqueConstraints = @UniqueConstraint(
        name = "uq_usage_quotas_key", columnNames = {"provider_id", "window_kind"}))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageQuota extends BaseEntity {

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "provider_id", nullable = false)
    private UUID providerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "window_kind", nullable = false, columnDefinition = "TEXT")
    private UsageWindowKind window;

    @Column(name = "limit_amount", nullable = false)
    private Long limitAmount;
}
