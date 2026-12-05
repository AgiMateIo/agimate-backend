package ru.agimate.controlapi.database.enums;

/**
 * How a journal row's cost was obtained: {@link #REPORTED} — the provider stated the money amount,
 * {@link #ESTIMATE} — computed from a known tariff, {@link #ESTIMATE_FALLBACK} — computed from the
 * conservative fallback rates because the model has no price, {@link #FREE} — nothing is charged.
 */
public enum PricingMode {
    REPORTED,
    ESTIMATE,
    ESTIMATE_FALLBACK,
    FREE
}
