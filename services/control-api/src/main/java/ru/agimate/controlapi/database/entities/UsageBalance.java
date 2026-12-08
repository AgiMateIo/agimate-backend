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
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Current spend of one slice inside one window: points, tokens and calls, with no time in the key.
 * The window start lives in {@link UsageWindow}, so a reset zeroes every slice at once. The key
 * {@code uq_usage_balances_key} is {@code UNIQUE NULLS NOT DISTINCT} — a NULL component means "any"
 * — which JPA cannot express, so the upsert in
 * {@link ru.agimate.controlapi.database.repositories.UsageBalanceRepository} targets the constraint
 * by name.
 */
@Entity
@Table(name = "usage_balances")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageBalance extends BaseEntity {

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

    /** Who paid: the plan sums only {@link UsagePayer#PLATFORM} rows, the provider screen both. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payer", nullable = false, columnDefinition = "TEXT")
    private UsagePayer payer;

    /** LLM rows only. */
    @Column(name = "provider_id")
    private UUID providerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "resource", nullable = false, columnDefinition = "TEXT")
    private UsageResource resource;

    /** LLM rows only: the purpose the call was made for. */
    @Column(name = "model_purpose", columnDefinition = "TEXT")
    private String modelPurpose;

    /** TOOL rows only. */
    @Column(name = "connector_code", columnDefinition = "TEXT")
    private String connectorCode;

    /** TOOL rows only. */
    @Column(name = "tool_name", columnDefinition = "TEXT")
    private String toolName;

    @Column(name = "points", nullable = false, precision = 20, scale = 6)
    private BigDecimal points;

    @Column(name = "tokens", nullable = false)
    private long tokens;

    @Column(name = "requests", nullable = false)
    private int requests;
}
