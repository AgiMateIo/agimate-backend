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
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.util.UUID;

/**
 * Quota at a provider — the wallet's ceiling — or a resource quota that is not tied to a provider
 * (an LLM purpose or a connector tool). A provider row leaves every resource field empty; a resource
 * row is matched by {@code resource} and its purpose or tool instead of a provider. One active quota
 * per scope, window and metric is kept by {@code uq_usage_quotas_key}, whose
 * {@code UNIQUE NULLS NOT DISTINCT} shape JPA cannot express.
 */
@Entity
@Table(name = "usage_quotas")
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

    @Column(name = "provider_id")
    private UUID providerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "window_kind", nullable = false, columnDefinition = "TEXT")
    private SlidingWindow window;

    @Column(name = "limit_amount", nullable = false)
    private Long limitAmount;

    /**
     * A resource quota is matched by its shape: LLM rows carry a purpose, TOOL rows a connector and
     * a tool, and both have no provider. A provider row leaves all four empty.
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

    @Enumerated(EnumType.STRING)
    @Column(name = "metric", nullable = false, columnDefinition = "TEXT")
    @Builder.Default
    private QuotaMetric metric = QuotaMetric.TOKENS;
}
