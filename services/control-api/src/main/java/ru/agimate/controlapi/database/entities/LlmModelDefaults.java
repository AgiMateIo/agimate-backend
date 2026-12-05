package ru.agimate.controlapi.database.entities;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import ru.agimate.common.persistence.BaseEntity;
import ru.agimate.controlapi.database.enums.PriceOrigin;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * A curated capability and price fallback for models whose parameters cannot be discovered
 * (providers such as OpenAI and Anthropic return bare ids from {@code /models}). Global by
 * first-party model id — that id is unambiguous and there is no routing between hosters (aggregators
 * do return metadata and never reach this fallback).
 *
 * <p>Fallback-only and per-field: during {@code refreshModels} the null capability fields of
 * discovery are filled in from here (discovered wins), and {@code LlmPricer} reads a curated price
 * only when the provider's own row has none. The seed owns the price unless {@code price_origin} is
 * {@code MANUAL}. A missing row means capabilities are {@code unknown}, just as without the
 * reference table — no mandatory synchronisation with {@link LlmProviderModel}.
 */
@Entity
@Table(name = "llm_model_defaults", uniqueConstraints = {
        @UniqueConstraint(name = "uq_llm_model_defaults_model", columnNames = {"model"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmModelDefaults extends BaseEntity {

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    /** The model's id at the provider (e.g. {@code whisper-1}, {@code gpt-image-1}). */
    @Column(name = "model", nullable = false, columnDefinition = "TEXT")
    private String model;

    @Column(name = "display_name", columnDefinition = "TEXT")
    private String displayName;

    @Column(name = "context_window")
    private Integer contextWindow;

    @Column(name = "max_output_tokens")
    private Integer maxOutputTokens;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input_modalities", columnDefinition = "JSONB")
    private List<String> inputModalities;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "output_modalities", columnDefinition = "JSONB")
    private List<String> outputModalities;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "supported_parameters", columnDefinition = "JSONB")
    private List<String> supportedParameters;

    /** Prices are points per million tokens; null falls through to the next merge level. */
    @Column(name = "input_points_per_mtok", precision = 20, scale = 6)
    private BigDecimal inputPointsPerMtok;

    @Column(name = "output_points_per_mtok", precision = 20, scale = 6)
    private BigDecimal outputPointsPerMtok;

    @Column(name = "cache_read_points_per_mtok", precision = 20, scale = 6)
    private BigDecimal cacheReadPointsPerMtok;

    @Column(name = "cache_write_points_per_mtok", precision = 20, scale = 6)
    private BigDecimal cacheWritePointsPerMtok;

    /** Flat price of a call, for models billed per image rather than per token. */
    @Column(name = "call_points", precision = 20, scale = 6)
    private BigDecimal callPoints;

    /** Null while no price is known; the seed re-applies every row that is not {@code MANUAL}. */
    @Enumerated(EnumType.STRING)
    @Column(name = "price_origin", columnDefinition = "TEXT")
    private PriceOrigin priceOrigin;

    /**
     * The row is maintained by hand: the shipped snapshot skips it whole — capabilities and prices
     * alike — until an admin resets it.
     */
    @Column(name = "manual", nullable = false)
    @Builder.Default
    private boolean manual = false;
}
