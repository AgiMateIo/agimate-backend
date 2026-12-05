package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.LlmPurpose;

import java.util.UUID;

/**
 * The subject a quota bounds: one provider's wallet, one model purpose across the platform's
 * providers, or one connector tool. A quota row is matched to exactly one of these by its shape, so
 * the totals of a scope and the quota that limits it always read the same counters.
 */
public sealed interface QuotaScope
        permits QuotaScope.ProviderScope, QuotaScope.LlmScope, QuotaScope.ToolScope {

    /** A provider's spend by the user — the wallet ceiling and the platform free tier. */
    record ProviderScope(UUID providerId) implements QuotaScope {
    }

    /** Spend on one model purpose across the platform's enabled providers. */
    record LlmScope(LlmPurpose purpose) implements QuotaScope {
    }

    /** Spend on one connector tool. */
    record ToolScope(String connectorCode, String toolName) implements QuotaScope {
    }
}
