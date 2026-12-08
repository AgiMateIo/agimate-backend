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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A 3-hour bucket of usage (UTC from midnight): points, tokens and calls of one resource for one
 * user. The natural key is
 * {@code (provider_id, resource, model_purpose, connector_code, tool_name, user_id, bucket_start)}
 * with {@code UNIQUE NULLS NOT DISTINCT} — JPA cannot express it, so the upsert in
 * {@link ru.agimate.controlapi.database.repositories.UsageCounterRepository} targets the constraint
 * by name.
 */
@Entity
@Table(name = "usage_counters")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageCounter extends BaseEntity {

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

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

    /** LLM rows only. */
    @Column(name = "provider_id")
    private UUID providerId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "bucket_start", nullable = false)
    private LocalDateTime bucketStart;

    @Column(name = "points", nullable = false, precision = 20, scale = 6)
    private BigDecimal points;

    @Column(name = "tokens", nullable = false)
    private Long tokens;

    @Column(name = "requests", nullable = false)
    private Integer requests;

    /** Who paid for the bucket; the plan sums only {@link UsagePayer#PLATFORM} rows. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payer", nullable = false, columnDefinition = "TEXT")
    private UsagePayer payer;
}
