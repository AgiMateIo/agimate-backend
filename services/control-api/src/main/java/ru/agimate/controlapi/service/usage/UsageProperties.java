package ru.agimate.controlapi.service.usage;

import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.math.BigDecimal;

/**
 * Usage accounting settings. The rates are points (cents of a US dollar) per million tokens and
 * are used only when neither the provider nor the curated defaults know the model's price.
 */
@Slf4j
@Component
@ConfigurationProperties(prefix = "app.usage")
@Getter
@Setter
public class UsageProperties {

    /**
     * A bucket must outlive the longest sliding window, or a quota reading that window would sum
     * only the journal tail and silently undercount. One day of headroom covers the bucket's own
     * 3-hour granularity and the moment the purge runs.
     */
    static final int MIN_COUNTER_RETENTION_DAYS =
            (int) UsageWindowKind.WEEK.duration().toDays() + 1;

    /** Roubles per US dollar: converts a provider-reported amount in roubles into points. */
    private BigDecimal rubPerUsd = BigDecimal.valueOf(100);

    private BigDecimal inputPointsPerMtok = BigDecimal.valueOf(1000);

    private BigDecimal outputPointsPerMtok = BigDecimal.valueOf(4000);

    private BigDecimal cacheReadPointsPerMtok = BigDecimal.valueOf(100);

    private BigDecimal cacheWritePointsPerMtok = BigDecimal.valueOf(1000);

    private int counterRetentionDays = 90;

    public void setCounterRetentionDays(int counterRetentionDays) {
        if (counterRetentionDays < MIN_COUNTER_RETENTION_DAYS) {
            log.warn("app.usage.counter-retention-days={} is below the {}-day floor of the longest "
                            + "quota window; clamping to {}",
                    counterRetentionDays, MIN_COUNTER_RETENTION_DAYS, MIN_COUNTER_RETENTION_DAYS);
            this.counterRetentionDays = MIN_COUNTER_RETENTION_DAYS;
            return;
        }
        this.counterRetentionDays = counterRetentionDays;
    }
}
