package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.PricingMode;

/** The price of one connector tool call; a tool without a tariff row is free. */
public record ToolPrice(Points points, PricingMode mode) {
}
