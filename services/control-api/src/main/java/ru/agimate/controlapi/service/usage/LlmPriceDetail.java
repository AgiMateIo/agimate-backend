package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.PricingMode;

import java.math.BigDecimal;

/**
 * The effective price of a model together with where each field came from — the admin price sheet
 * ("this number is yours, that one is the provider's"). {@link #toPrice()} drops the provenance for
 * the metering path, which bills by value only.
 */
public record LlmPriceDetail(RatedPrice input, RatedPrice output, RatedPrice cacheRead,
                             RatedPrice cacheWrite, RatedPrice call, PricingMode mode) {

    public LlmPrice toPrice() {
        return new LlmPrice(input.value(), output.value(), cacheRead.value(), cacheWrite.value(),
                call.value(), mode);
    }

    /** A price in points per million tokens ({@code call} — points per call) and its origin. */
    public record RatedPrice(BigDecimal value, PriceSource source) {
    }
}
