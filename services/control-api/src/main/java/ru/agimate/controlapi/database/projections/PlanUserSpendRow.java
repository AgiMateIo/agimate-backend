package ru.agimate.controlapi.database.projections;

import java.math.BigDecimal;
import java.util.UUID;

/** One journal slice grouped by user, with the platform and BYOK spend of that user side by side. */
public record PlanUserSpendRow(UUID planId,
                               UUID userId,
                               BigDecimal platformPoints,
                               long platformCalls,
                               BigDecimal byokPoints,
                               long byokCalls) {
}
