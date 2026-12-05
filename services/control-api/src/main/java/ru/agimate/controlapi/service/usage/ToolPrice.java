package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.PricingMode;

/** The price of one connector tool call; a tool without a tariff row is free. */
public record ToolPrice(Points points, PricingMode mode) {

    /**
     * Only a priced call with a non-zero tariff reaches the journal. The rule lives here because
     * both the meter and the recovery job need it before writing anything.
     */
    public boolean billable() {
        return mode != PricingMode.FREE && points.toBigDecimal().signum() != 0;
    }
}
