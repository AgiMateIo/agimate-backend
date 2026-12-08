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
import ru.agimate.common.persistence.BaseEntity;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One limit of a {@link UsagePlan}: the plan-wide limit of a window when every resource column is
 * empty, or a cap of a slice inside it. The key {@code uq_usage_plan_limits_key} is
 * {@code UNIQUE NULLS NOT DISTINCT}, which JPA cannot express, so the entity declares no unique
 * constraint.
 */
@Entity
@Table(name = "usage_plan_limits")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsagePlanLimit extends BaseEntity {

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "plan_id", nullable = false)
    private UUID planId;

    @Enumerated(EnumType.STRING)
    @Column(name = "window_kind", nullable = false, columnDefinition = "TEXT")
    private UsageWindowKind window;

    @Column(name = "limit_points", nullable = false, precision = 20, scale = 6)
    private BigDecimal limitPoints;

    /**
     * A slice is matched by its shape: LLM rows carry a purpose, TOOL rows a connector and a tool,
     * and a plan-wide limit leaves all four empty.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "resource", columnDefinition = "TEXT")
    private UsageResource resource;

    @Column(name = "model_purpose", columnDefinition = "TEXT")
    private String modelPurpose;

    @Column(name = "connector_code", columnDefinition = "TEXT")
    private String connectorCode;

    @Column(name = "tool_name", columnDefinition = "TEXT")
    private String toolName;
}
