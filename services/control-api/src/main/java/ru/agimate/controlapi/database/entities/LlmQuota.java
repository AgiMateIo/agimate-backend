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
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;

import java.util.UUID;

/**
 * Quota at a provider: either the platform one (free tier, USER — «N per user per window») or BYOK
 * (TOTAL — the wallet's ceiling, AGENT — a limit per agent), or a resource quota that is not tied to
 * a provider (an LLM purpose or a connector tool). Rows are templates with no {@code subject_id}:
 * {@code subject_kind} says whose usage the {@code limit_amount} bounds, while a resource row is
 * matched by {@code resource} and its purpose or tool. One active quota per (provider, subject,
 * window) — UNIQUE.
 *
 * <p>The columns keep their historical names ({@code win}, {@code limit_tokens}) until the rename
 * migration; the entity already uses the target vocabulary.
 */
@Entity
@Table(name = "llm_quotas", uniqueConstraints = {
        @UniqueConstraint(name = "uq_llm_quotas_llm_provider_id_subject_kind_win",
                columnNames = {"llm_provider_id", "subject_kind", "win"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmQuota extends BaseEntity {

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "llm_provider_id")
    private UUID llmProviderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "subject_kind", columnDefinition = "TEXT")
    private UsageSubjectKind subjectKind;

    @Enumerated(EnumType.STRING)
    @Column(name = "win", nullable = false, columnDefinition = "TEXT")
    private SlidingWindow window;

    @Column(name = "limit_tokens", nullable = false)
    private Long limitAmount;

    /**
     * A resource quota is matched by its shape instead of a subject: LLM rows carry a purpose, TOOL
     * rows a connector and a tool, and both have no provider and no subject. A provider row leaves
     * all four empty.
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
