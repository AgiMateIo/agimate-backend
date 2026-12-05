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
import ru.agimate.controlapi.database.enums.PriceOrigin;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The price of one connector tool call in points. A tool with no row is free; the seed re-applies
 * every row whose {@code price_origin} is not {@link PriceOrigin#MANUAL}.
 */
@Entity
@Table(name = "tool_tariffs", uniqueConstraints = {
        @UniqueConstraint(name = "uq_tool_tariffs_key", columnNames = {"connector_code", "tool_name"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolTariff extends BaseEntity {

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "connector_code", nullable = false, columnDefinition = "TEXT")
    private String connectorCode;

    @Column(name = "tool_name", nullable = false, columnDefinition = "TEXT")
    private String toolName;

    @Column(name = "points_per_call", nullable = false, precision = 20, scale = 6)
    private BigDecimal pointsPerCall;

    @Enumerated(EnumType.STRING)
    @Column(name = "price_origin", nullable = false, columnDefinition = "TEXT")
    @Builder.Default
    private PriceOrigin priceOrigin = PriceOrigin.SEED;
}
