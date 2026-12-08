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
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Journal of usage (per call): the source of truth for usage accounting, audit and debugging.
 * Report idempotency is UNIQUE {@code call_id} (the LLM call's DBOS workflow id or the
 * {@code tool:} id); the insert uses a native {@code ON CONFLICT DO NOTHING}, and the counters are
 * incremented only for a new row.
 */
@Entity
@Table(name = "usage_log", uniqueConstraints = {
        @UniqueConstraint(name = "uq_llm_usage_log_call_id", columnNames = {"call_id"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UsageLog extends BaseEntity {

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "call_id", nullable = false, columnDefinition = "TEXT")
    private String callId;

    /** agent_runs.id (the LLM call's parent workflow); null when the worker does not know it. */
    @Column(name = "run_id")
    private UUID runId;

    @Column(name = "agent_id", nullable = false)
    private UUID agentId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    /** Null for tool rows. */
    @Column(name = "provider_id")
    private UUID providerId;

    /** Null for tool rows. */
    @Column(name = "model", columnDefinition = "TEXT")
    private String model;

    @Column(name = "input_tokens", nullable = false)
    private Integer inputTokens;

    @Column(name = "output_tokens", nullable = false)
    private Integer outputTokens;

    @Column(name = "cache_read_tokens")
    private Integer cacheReadTokens;

    @Column(name = "cache_write_tokens")
    private Integer cacheWriteTokens;

    @Enumerated(EnumType.STRING)
    @Column(name = "resource", nullable = false, columnDefinition = "TEXT")
    private UsageResource resource;

    @Column(name = "model_purpose", columnDefinition = "TEXT")
    private String modelPurpose;

    @Column(name = "connector_code", columnDefinition = "TEXT")
    private String connectorCode;

    @Column(name = "tool_name", columnDefinition = "TEXT")
    private String toolName;

    @Column(name = "connection_id")
    private UUID connectionId;

    @Column(name = "points", precision = 20, scale = 6)
    private BigDecimal points;

    /** Stored as text: an ordinal would silently corrupt history if {@link PricingMode} reorders. */
    @Enumerated(EnumType.STRING)
    @Column(name = "pricing_mode", columnDefinition = "TEXT")
    private PricingMode pricingMode;

    /**
     * The provider-reported amount in rubles; present whenever the provider stated one, even when
     * the rate was unusable and the points are an estimate.
     */
    @Column(name = "cost_rub", precision = 20, scale = 6)
    private BigDecimal costRub;

    /** The exchange rate used to convert {@link #costRub} into points, kept for reproducibility. */
    @Column(name = "rub_per_usd", precision = 20, scale = 6)
    private BigDecimal rubPerUsd;

    /** Who paid for the call; the plan sums only {@link UsagePayer#PLATFORM} rows. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payer", nullable = false, columnDefinition = "TEXT")
    private UsagePayer payer;
}
