package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * A normalized charge: both public entry points price their report into this shape, so the journal
 * row and the bucket increment always see the same numbers.
 */
record UsageCharge(
        String callId,
        UUID runId,
        UUID agentId,
        UUID userId,
        UsageResource resource,
        UUID providerId,
        String model,
        LlmPurpose modelPurpose,
        String connectorCode,
        String toolName,
        UUID connectionId,
        int inputTokens,
        int outputTokens,
        Integer cacheReadTokens,
        Integer cacheWriteTokens,
        Points points,
        PricingMode pricingMode,
        BigDecimal costRub,
        BigDecimal rubPerUsd,
        UsagePayer payer,
        LocalDateTime occurredAt) {
}
