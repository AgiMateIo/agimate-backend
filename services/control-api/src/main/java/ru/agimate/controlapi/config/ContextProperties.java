package ru.agimate.controlapi.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The context budget shared by the platform's context policies: a 1M-token model window is not a
 * budget anyone wants to fill, so every model is budgeted against at most
 * {@code effectiveWindowTokens}. Compaction thresholds and (later) worker budgets read the effective
 * window, not the raw one.
 */
@Component
@ConfigurationProperties(prefix = "app.context")
@Getter
@Setter
public class ContextProperties {

    /** Ceiling on the effective window, in tokens; zero or less disables the cap. */
    private int effectiveWindowTokens = 262_144;

    /** The window to budget against: the model's own, capped; {@code null} when the model window is unknown. */
    public Integer effectiveWindow(Integer modelWindow) {
        if (modelWindow == null || effectiveWindowTokens <= 0) {
            return modelWindow;
        }
        return Math.min(modelWindow, effectiveWindowTokens);
    }
}
