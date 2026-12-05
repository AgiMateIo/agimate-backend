package ru.agimate.controlapi.connectors.internal.platform.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * View models of the LLM tools of the platform connector ({@code PlatformLlmToolService}): providers,
 * provider models, the provider catalog, quotas, agent-LLM bindings and usage. Flat and
 * LLM-friendly (public ids as strings), assembled by the connector from the repositories and the
 * service-layer commands. See {@link PlatformDtos} for the shared-file rules.
 *
 * <p>Secrets never travel through tools in either direction: no record here carries an {@code apiKey}
 * — providers expose {@code apiKeyMask} only (a masked form, e.g. {@code sk-AbCd...WxYz}), and
 * creation is a setup link ({@link LlmProviderSetup}), not a tool-created row.
 */
public final class PlatformLlmDtos {

    private PlatformLlmDtos() {
    }

    // ---- providers -------------------------------------------------------------------------

    /** {@code create_llm_provider} answer: the tool writes nothing — a link the user opens to enter the key. */
    public record LlmProviderSetup(String status, String setupUrl) {
    }

    public record LlmProviderList(List<LlmProviderBrief> items, boolean truncated) {
    }

    public record LlmProviderBrief(String id, String name, String providerType, String baseUrl,
                                   String apiKeyMask, boolean enabled, String modelsRefreshedAt) {
    }

    /** The brief plus the full configuration — the model-facing shape of get/create/update. */
    public record LlmProviderDetail(String id, String name, String providerType, String baseUrl,
                                    String apiKeyMask, boolean enabled, String modelsRefreshedAt,
                                    Map<String, List<String>> purposePriority,
                                    Map<String, Object> extraBody, String mediaTransport) {
    }

    // ---- provider models -------------------------------------------------------------------

    public record LlmProviderModelList(List<LlmProviderModel> models, boolean truncated) {
    }

    public record LlmProviderModel(String id, String model, String displayName, Integer contextWindow,
                                   Integer maxOutputTokens, List<String> inputModalities,
                                   List<String> outputModalities, String status,
                                   Map<String, Object> extraBody) {
    }

    // ---- provider catalog ------------------------------------------------------------------

    public record LlmProviderCatalogList(List<LlmProviderCatalogEntry> items) {
    }

    public record LlmProviderCatalogEntry(String code, String name, String description, String providerType,
                                          String baseUrl, String mediaTransport,
                                          Map<String, List<String>> purposePriority,
                                          String apiKeyUrl, Map<String, Object> extraBody,
                                          boolean enabled) {
    }

    // ---- quotas ----------------------------------------------------------------------------

    public record UsageQuotaList(List<UsageQuotaItem> items, boolean truncated) {
    }

    public record UsageQuotaItem(String id, String window, String metric, long limitAmount) {
    }

    // ---- agent LLM bindings ----------------------------------------------------------------

    public record AgentLlmBindingList(List<AgentLlmBinding> items, boolean truncated) {
    }

    /** {@code priority} is the position in the purpose's chain — the resolver tries the lower ones first. */
    public record AgentLlmBinding(String purpose, int priority, String providerId, String providerName,
                                  String model, boolean active, String source) {
    }

    /** One link of a chain as the tool takes it: the provider and the model, in the caller's order. */
    public record AgentLlmBindingInput(String providerId, String model) {
    }

    // ---- usage -----------------------------------------------------------------------------

    public record LlmUsageList(List<LlmUsageItem> items, boolean truncated) {
    }

    public record LlmUsageItem(String providerId, String providerName, String source,
                               List<LlmUsageWindow> windows) {
    }

    /** One sliding window ending now: spend, and the remaining of each of the provider's quotas. */
    public record LlmUsageWindow(String window, String windowStart, BigDecimal points, long tokens,
                                 long requests, List<LlmUsageQuota> quotas) {
    }

    public record LlmUsageQuota(String metric, long limitAmount, BigDecimal remaining) {
    }
}
