package ru.agimate.controlapi.service.usage;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Usage accounting settings. The rates are points (cents of a US dollar) per million tokens and
 * are used only when neither the provider nor the curated defaults know the model's price.
 */
@Component
@ConfigurationProperties(prefix = "app.usage")
@Getter
@Setter
public class UsageProperties {

    /** Roubles per US dollar: converts a provider-reported amount in roubles into points. */
    private BigDecimal rubPerUsd = BigDecimal.valueOf(100);

    private BigDecimal inputPointsPerMtok = BigDecimal.valueOf(1000);

    private BigDecimal outputPointsPerMtok = BigDecimal.valueOf(4000);

    private BigDecimal cacheReadPointsPerMtok = BigDecimal.valueOf(100);

    private BigDecimal cacheWritePointsPerMtok = BigDecimal.valueOf(1000);

    private int counterRetentionDays = 90;
}
