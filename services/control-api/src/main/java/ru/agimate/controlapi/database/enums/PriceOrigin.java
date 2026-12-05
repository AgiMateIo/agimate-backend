package ru.agimate.controlapi.database.enums;

/** Where a price came from: entered by hand, taken from the seeded catalogue, or reported by the provider. */
public enum PriceOrigin {
    MANUAL,
    SEED,
    PROVIDER
}
