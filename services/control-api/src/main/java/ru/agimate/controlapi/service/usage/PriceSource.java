package ru.agimate.controlapi.service.usage;

/**
 * Where an effective price of one field came from. {@code NONE} means no source priced the field at
 * all — the effective value is zero, not a configured rate.
 */
public enum PriceSource {
    MANUAL,
    PROVIDER,
    SEED,
    FALLBACK,
    NONE
}
