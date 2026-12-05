package ru.agimate.controlapi.connectors.internal.platform;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ru.agimate.common.rest.error.BaseHttpStatusException;
import ru.agimate.controlapi.connectors.core.AgentTimestamps;
import ru.agimate.controlapi.connectors.core.ConnectorException;
import ru.agimate.controlapi.connectors.core.annotation.Tool;
import ru.agimate.controlapi.connectors.core.annotation.ToolAnnotations;
import ru.agimate.controlapi.connectors.core.annotation.ToolParam;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformDtos.OperationResult;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.AgentLlmBinding;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.AgentLlmBindingInput;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.AgentLlmBindingList;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmProviderBrief;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmProviderCatalogEntry;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmProviderCatalogList;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmProviderDetail;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmProviderList;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmProviderModel;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmProviderModelList;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmProviderSetup;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.UsageQuotaItem;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.UsageQuotaList;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmUsageItem;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmUsageList;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmUsageQuota;
import ru.agimate.controlapi.connectors.internal.platform.dto.PlatformLlmDtos.LlmUsageWindow;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentLlm;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.entities.PlatformLlm;
import ru.agimate.controlapi.database.enums.AgentType;
import ru.agimate.controlapi.database.enums.LlmProviderType;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.LlmSource;
import ru.agimate.controlapi.database.enums.MediaTransportType;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.repositories.AgentLlmRepository;
import ru.agimate.controlapi.database.repositories.AgentRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderCatalogRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderModelRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.PlatformLlmRepository;
import ru.agimate.controlapi.service.AgentLlmService;
import ru.agimate.controlapi.service.LlmProviderService;
import ru.agimate.controlapi.service.dto.llm.LlmProviderUpdateCommand;
import ru.agimate.controlapi.service.dto.llm.LlmUsageSnapshot;
import ru.agimate.controlapi.service.llm.LlmUsageQueryService;
import ru.agimate.controlapi.service.usage.QuotaScope.ProviderScope;
import ru.agimate.controlapi.service.usage.UsageQuotaService;

import java.nio.charset.StandardCharsets;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Tools of the platform connector's LLM module — the meta-agent manages LLM providers (BYOK), their
 * quotas, agent↔provider bindings and usage on behalf of its human owner ({@code env.userId}). A thin
 * adapter: reads come from the repositories, writes go through the existing services (command
 * overloads, so as not to drag in {@code controller/**}). Domain {@link BaseHttpStatusException}s are
 * translated into {@link ConnectorException} so the message reaches the agent. Shared guards and
 * parsing live in {@link PlatformToolsSupport}.
 *
 * <p>Secrets never travel through tools in either direction: {@code apiKey} is not a parameter of any
 * tool here — providers are created and their keys rotated by the user on the UI page a setup link
 * opens ({@code create_llm_provider}), and no tool ever returns a key — providers report
 * {@code apiKeyMask} only (the service's masked form).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PlatformLlmToolService {

    private final LlmProviderRepository llmProviderRepository;
    private final PlatformLlmRepository platformLlmRepository;
    private final LlmProviderModelRepository llmProviderModelRepository;
    private final LlmProviderCatalogRepository llmProviderCatalogRepository;
    private final AgentLlmRepository agentLlmRepository;
    private final AgentRepository agentRepository;
    private final LlmProviderService llmProviderService;
    private final UsageQuotaService usageQuotaService;
    private final AgentLlmService agentLlmService;
    private final LlmUsageQueryService llmUsageQueryService;

    /** Base of the UI deep links this module hands out ({@code create_llm_provider}). */
    @Value("${app.frontend.base-url}")
    private String frontendBaseUrl;

    // ---- providers -------------------------------------------------------------------------

    @Tool(name = "list_llm_providers",
            description = "List your LLM providers (BYOK). The platform/free-tier provider is not "
                    + "shown — it is managed by the platform admin. apiKeyMask is a masked form "
                    + "(prefix + first 4 + … + last 4); the key itself is never returned",
            annotations = @ToolAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
    public LlmProviderList listLlmProviders() {
        var capped = PlatformToolsSupport.cap(llmProviderRepository
                .findAllByUserIdOrderByCreatedAtDesc(PlatformToolsSupport.userId()).stream()
                .limit(PlatformToolsSupport.MAX_LISTING + 1)
                .map(this::toBrief)
                .toList());
        return new LlmProviderList(capped.items(), capped.truncated());
    }

    @Tool(name = "get_llm_provider",
            description = "Get one of your LLM providers with its full configuration: models allowed "
                    + "per purpose, provider-level extra body and the media transport. apiKeyMask is "
                    + "a masked form; the key itself is never returned",
            annotations = @ToolAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
    public LlmProviderDetail getLlmProvider(@ToolParam("Provider public ID") String id) {
        LlmProvider provider = PlatformToolsSupport.domain(() -> llmProviderService
                .requireOwned(PlatformToolsSupport.parseUuid(id, "id"), PlatformToolsSupport.userId()));
        return toDetail(provider);
    }

    @Tool(name = "create_llm_provider",
            description = "Start adding an LLM provider. providerType: OPENAI, ANTHROPIC, GEMINI or "
                    + "OPENAI_COMPATIBLE. Returns a setup link the user opens to enter the API key — "
                    + "secrets are never handled here and the provider row is created by the UI, not "
                    + "by this tool. Use list_llm_provider_catalog first to pick the exact baseUrl "
                    + "form; models per purpose are configured afterwards via update_llm_provider. "
                    + "After the user finishes, call list_llm_providers",
            annotations = @ToolAnnotations(destructiveHint = false, openWorldHint = false))
    public LlmProviderSetup createLlmProvider(
            @ToolParam("Human-readable name, unique per user") String name,
            @ToolParam("Provider type: OPENAI, ANTHROPIC, GEMINI, OPENAI_COMPATIBLE") String providerType,
            @ToolParam(value = "Custom base URL (required for OPENAI_COMPATIBLE)", required = false)
            String baseUrl) {
        String displayName = PlatformToolsSupport.requireText(name, "name");
        LlmProviderType type = requireEnum(LlmProviderType.class, providerType, "providerType");
        String normalizedBaseUrl = PlatformToolsSupport.blankToNull(baseUrl);
        if (type == LlmProviderType.OPENAI_COMPATIBLE && normalizedBaseUrl == null) {
            throw new ConnectorException("Parameter 'baseUrl' is required for OPENAI_COMPATIBLE providers");
        }
        // The pattern of create_connection: the tool writes nothing — it opens the UI page that
        // collects the secret. The route is a frontend dependency: /llm-providers/new does not exist
        // yet and is the page where the user pastes the key (prefilled from these query parameters).
        StringBuilder url = new StringBuilder(frontendBaseUrl)
                .append("/llm-providers/new?providerType=")
                .append(URLEncoder.encode(type.name(), StandardCharsets.UTF_8))
                .append("&name=")
                .append(URLEncoder.encode(displayName, StandardCharsets.UTF_8));
        if (normalizedBaseUrl != null) {
            url.append("&baseUrl=").append(URLEncoder.encode(normalizedBaseUrl, StandardCharsets.UTF_8));
        }
        return new LlmProviderSetup("setup_required", url.toString());
    }

    @Tool(name = "update_llm_provider",
            description = "Partial update of an LLM provider; omitted params are kept. Key rotation and "
                    + "endpoint (baseUrl) changes are never tool parameters — the user makes them on the "
                    + "provider page in the UI (the stored key is sent to the provider's endpoint on "
                    + "refresh, so the endpoint is a secret-side attribute). purposePriority/extraBody: "
                    + "an empty map clears, an omitted one keeps the current value",
            annotations = @ToolAnnotations(destructiveHint = false, openWorldHint = false))
    public LlmProviderDetail updateLlmProvider(
            @ToolParam("Provider public ID") String id,
            @ToolParam(value = "New name (unique per user)", required = false) String name,
            @ToolParam(value = "Models allowed per purpose; empty map clears, omitted keeps",
                    required = false) Map<String, List<String>> purposePriority,
            @ToolParam(value = "Provider-level extra body fields; empty map clears, omitted keeps",
                    required = false) Map<String, Object> extraBody,
            @ToolParam(value = "Media transport: CHAT_MODALITIES or MEDIA_ENDPOINT; omitted keeps",
                    required = false) String mediaTransport,
            @ToolParam(value = "Enable or disable the provider", required = false) Boolean enabled) {
        UUID providerId = PlatformToolsSupport.parseUuid(id, "id");
        PlatformToolsSupport.domain(
                () -> llmProviderService.requireOwned(providerId, PlatformToolsSupport.userId()));
        // PATCH semantics: raw values go into the command — null = keep (the service resolves),
        // an empty purposePriority/extraBody map = clear. apiKey and baseUrl are always null:
        // rotation and endpoint changes are UI acts — the stored key is sent to the endpoint on
        // refresh, so letting the model move the endpoint would let it redirect the key.
        LlmProviderUpdateCommand command = new LlmProviderUpdateCommand(
                name,
                null,
                null,
                toPurposePriority(purposePriority),
                extraBody,
                optionalEnum(MediaTransportType.class, mediaTransport, "mediaTransport"),
                enabled);
        LlmProvider provider = PlatformToolsSupport.domain(
                () -> llmProviderService.update(providerId, PlatformToolsSupport.userId(), command));
        return toDetail(provider);
    }

    @Tool(name = "delete_llm_provider",
            description = "Delete one of your LLM providers. Cascades to its agent bindings: the next "
                    + "binding of each purpose's chain takes over, and an agent may be left without a "
                    + "CHAT binding — that is a valid BYOK state with a clear refusal, not an error. "
                    + "Deletes the stored key. Platform providers are managed by the platform admin",
            annotations = @ToolAnnotations(destructiveHint = true, openWorldHint = false))
    public OperationResult deleteLlmProvider(@ToolParam("Provider public ID") String id) {
        UUID providerId = PlatformToolsSupport.parseUuid(id, "id");
        PlatformToolsSupport.domain(() -> {
            llmProviderService.delete(providerId, PlatformToolsSupport.userId(), false);
            return null;
        });
        return new OperationResult(true, "LLM provider deleted");
    }

    // ---- provider models -------------------------------------------------------------------

    @Tool(name = "refresh_llm_provider_models",
            description = "Sync the provider's model registry from the provider's /models endpoint "
                    + "using the stored key (this also validates the key). Models that disappeared "
                    + "become UNAVAILABLE rather than being deleted. An empty listing leaves statuses "
                    + "alone. Returns the registry after the refresh",
            annotations = @ToolAnnotations(destructiveHint = false, openWorldHint = false),
            timeoutSeconds = 120)
    public LlmProviderModelList refreshLlmProviderModels(@ToolParam("Provider public ID") String id) {
        UUID providerId = PlatformToolsSupport.parseUuid(id, "id");
        PlatformToolsSupport.domain(
                () -> llmProviderService.requireOwned(providerId, PlatformToolsSupport.userId()));
        // The controller-DTO return is discarded — the registry is re-read below.
        PlatformToolsSupport.domain(() -> {
            llmProviderService.refreshModels(providerId, PlatformToolsSupport.userId(), false);
            return null;
        });
        return listModels(providerId, null);
    }

    @Tool(name = "list_llm_provider_models",
            description = "List the provider's model registry: discovery metadata, availability "
                    + "status and per-model extra body. Refresh it with refresh_llm_provider_models. "
                    + "Models are sorted by name and the listing stops at the first 100 — pass search "
                    + "to narrow to a substring of the model or display name when the registry is "
                    + "larger",
            annotations = @ToolAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
    public LlmProviderModelList listLlmProviderModels(
            @ToolParam("Provider public ID") String id,
            @ToolParam(value = "Only models whose model or display name contains this "
                    + "(case-insensitive substring)", required = false) String search) {
        UUID providerId = PlatformToolsSupport.parseUuid(id, "id");
        PlatformToolsSupport.domain(
                () -> llmProviderService.requireOwned(providerId, PlatformToolsSupport.userId()));
        return listModels(providerId, PlatformToolsSupport.blankToNull(search));
    }

    @Tool(name = "list_llm_provider_catalog",
            description = "The catalogue of known LLM gateways used to prefill the create form: exact "
                    + "baseUrl form, provider type, models to start from and where to get a key. Use "
                    + "before create_llm_provider",
            annotations = @ToolAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
    public LlmProviderCatalogList listLlmProviderCatalog() {
        List<LlmProviderCatalogEntry> items = llmProviderCatalogRepository
                .findByEnabledTrueOrderBySortOrderAscNameAsc().stream()
                .map(this::toCatalogEntry)
                .toList();
        return new LlmProviderCatalogList(items);
    }

    // ---- quotas ----------------------------------------------------------------------------

    @Tool(name = "list_llm_quotas",
            description = "List the quotas of one of your LLM providers: per metric (POINTS — money "
                    + "spent, TOKENS — raw tokens) and per sliding window (THREE_HOURS, DAY, WEEK, "
                    + "MONTH — always ending now)",
            annotations = @ToolAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
    public UsageQuotaList listUsageQuotas(@ToolParam("Provider public ID") String providerId) {
        UUID id = requireOwnedProvider(providerId);
        var capped = PlatformToolsSupport.cap(usageQuotaService.list(new ProviderScope(id)).stream()
                .limit(PlatformToolsSupport.MAX_LISTING + 1)
                .map(this::toQuotaItem)
                .toList());
        return new UsageQuotaList(capped.items(), capped.truncated());
    }

    @Tool(name = "create_llm_quota",
            description = "Create a quota on one of your LLM providers. metric: POINTS — money "
                    + "spent, TOKENS — raw tokens; window: THREE_HOURS, DAY, WEEK or MONTH (sliding, "
                    + "always ending now). Refused with a conflict when a quota for the same window "
                    + "and metric already exists — update it instead",
            annotations = @ToolAnnotations(destructiveHint = false, openWorldHint = false))
    public UsageQuotaItem createUsageQuota(
            @ToolParam("Provider public ID") String providerId,
            @ToolParam("Metric: POINTS or TOKENS") String metric,
            @ToolParam("Window: THREE_HOURS, DAY, WEEK or MONTH") String window,
            @ToolParam("Limit per window in the metric's units") Long limitAmount) {
        UUID id = requireOwnedProvider(providerId);
        long limit = requireLimit(limitAmount);
        UsageQuota quota = PlatformToolsSupport.domain(() -> usageQuotaService.create(new ProviderScope(id),
                requireEnum(SlidingWindow.class, window, "window"),
                requireEnum(QuotaMetric.class, metric, "metric"),
                limit));
        return toQuotaItem(quota);
    }

    @Tool(name = "update_llm_quota",
            description = "Update the limit of one of your LLM provider's quotas",
            annotations = @ToolAnnotations(destructiveHint = false, openWorldHint = false))
    public UsageQuotaItem updateUsageQuota(
            @ToolParam("Provider public ID") String providerId,
            @ToolParam("Quota public ID") String quotaId,
            @ToolParam("New limit per window in the quota's metric units") Long limitAmount) {
        UUID id = requireOwnedProvider(providerId);
        UsageQuota quota = requireQuotaOfProvider(id, quotaId);
        return toQuotaItem(PlatformToolsSupport.domain(
                () -> usageQuotaService.updateLimit(quota.getId(), requireLimit(limitAmount))));
    }

    @Tool(name = "delete_llm_quota",
            description = "Delete a quota of one of your LLM providers; that window and metric become "
                    + "unlimited again",
            annotations = @ToolAnnotations(destructiveHint = true, openWorldHint = false))
    public OperationResult deleteUsageQuota(
            @ToolParam("Provider public ID") String providerId,
            @ToolParam("Quota public ID") String quotaId) {
        UUID id = requireOwnedProvider(providerId);
        UsageQuota quota = requireQuotaOfProvider(id, quotaId);
        PlatformToolsSupport.domain(() -> {
            usageQuotaService.delete(quota.getId());
            return null;
        });
        return new OperationResult(true, "Quota deleted");
    }

    // ---- agent LLM bindings ----------------------------------------------------------------

    @Tool(name = "list_agent_llms",
            description = "List an agent's effective LLM configuration in chain order. A PLATFORM agent "
                    + "shows the platform's rows (all purposes for GENERIC; only IMAGE/VISION/AUDIO_IN/"
                    + "AUDIO_OUT for an external-brain agent) plus its own inactive bindings "
                    + "(active=false). A BYOK agent shows its own active bindings only",
            annotations = @ToolAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
    public AgentLlmBindingList listAgentLlms(@ToolParam("Agent public ID") String agentId) {
        // Read-only listing — no self-guard, same as list_agent_skills; owner scope stays.
        var agent = PlatformToolsSupport.ownedAgent(agentRepository,
                PlatformToolsSupport.parseUuid(agentId, "agentId"));
        var capped = PlatformToolsSupport.cap(effectiveBindings(agent).stream()
                .limit(PlatformToolsSupport.MAX_LISTING + 1)
                .toList());
        return new AgentLlmBindingList(capped.items(), capped.truncated());
    }

    @Tool(name = "set_agent_llm",
            description = "Replace the ordered chain of LLM bindings for a purpose on an agent you own. "
                    + "A non-empty chain on a PLATFORM agent switches it to BYOK in the same call; an "
                    + "empty list removes the purpose and never changes the source. The resolver takes "
                    + "the first eligible binding, so a fallback goes after the preferred one; at most "
                    + "five, no duplicate provider+model pair. purpose defaults to CHAT (the agent-loop "
                    + "model); IMAGE, VISION, AUDIO_IN and AUDIO_OUT are media model-as-tool bindings; "
                    + "ROUTINE serves the platform's chores (conversation compaction, session titles) and "
                    + "falls back to CHAT. Every model must exist in the provider's model registry if it "
                    + "is non-empty",
            annotations = @ToolAnnotations(destructiveHint = false, openWorldHint = false))
    public AgentLlmBindingList setAgentLlm(
            @ToolParam("Agent public ID") String agentId,
            @ToolParam("Ordered bindings [{providerId, model}, …]; an empty list removes the purpose")
            List<AgentLlmBindingInput> bindings,
            @ToolParam(value = "Purpose: CHAT (default), IMAGE, VISION, AUDIO_IN, AUDIO_OUT, ROUTINE",
                    required = false) String purpose) {
        UUID agent = requireOwnedAgent(agentId);
        LlmPurpose requested = optionalEnum(LlmPurpose.class, purpose, "purpose");
        LlmPurpose resolved = requested != null ? requested : LlmPurpose.CHAT;
        if (bindings == null) {
            throw new ConnectorException("Parameter 'bindings' is required (an empty list removes the purpose)");
        }
        List<AgentLlmService.Binding> chain = bindings.stream()
                .map(binding -> new AgentLlmService.Binding(
                        PlatformToolsSupport.parseUuid(binding.providerId(), "providerId"),
                        PlatformToolsSupport.requireText(binding.model(), "model")))
                .toList();
        List<AgentLlm> saved = PlatformToolsSupport.domain(() ->
                agentLlmService.setAgentLlm(agent, PlatformToolsSupport.userId(), resolved, chain));
        return new AgentLlmBindingList(toAgentLlmBindings(saved, true), false);
    }

    @Tool(name = "delete_agent_llm",
            description = "Remove every LLM binding of a given purpose from an agent you own. Under "
                    + "BYOK nothing is appended in its place: a missing CHAT binding is a clear refusal "
                    + "until a model is bound, and ROUTINE falls back to the agent's own CHAT model",
            annotations = @ToolAnnotations(destructiveHint = true, openWorldHint = false))
    public OperationResult deleteAgentLlm(
            @ToolParam("Agent public ID") String agentId,
            @ToolParam("Purpose whose binding is removed: CHAT, IMAGE, VISION, AUDIO_IN, AUDIO_OUT, ROUTINE")
            String purpose) {
        UUID agent = requireOwnedAgent(agentId);
        PlatformToolsSupport.domain(() -> {
            agentLlmService.delete(agent, PlatformToolsSupport.userId(),
                    PlatformToolsSupport.parseEnum(LlmPurpose.class, purpose, "purpose"));
            return null;
        });
        return new OperationResult(true, "LLM binding deleted");
    }

    // ---- usage -----------------------------------------------------------------------------

    @Tool(name = "get_llm_usage",
            description = "Your usage and remaining quota per provider, for the sliding windows "
                    + "THREE_HOURS, DAY, WEEK and MONTH (each ending now): points spent, tokens and "
                    + "calls. Own (BYOK) providers show whole-provider usage; each enabled platform "
                    + "provider is its own subject and shows your usage",
            annotations = @ToolAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
    public LlmUsageList getLlmUsage() {
        var capped = PlatformToolsSupport.cap(llmUsageQueryService
                .usageForUserSnapshot(PlatformToolsSupport.userId()).stream()
                .limit(PlatformToolsSupport.MAX_LISTING + 1)
                .map(this::toUsageItem)
                .toList());
        return new LlmUsageList(capped.items(), capped.truncated());
    }

    // ---- guards ----------------------------------------------------------------------------

    /** The provider-scoped guard of every quota tool: own or 404 (non-admin — the platform row is invisible). */
    private UUID requireOwnedProvider(String providerId) {
        UUID id = PlatformToolsSupport.parseUuid(providerId, "providerId");
        PlatformToolsSupport.domain(() -> llmProviderService.requireOwned(id, PlatformToolsSupport.userId()));
        return id;
    }

    /**
     * The agent-scoped guard of the agent-LLM tools: an agent does not manage itself, and only the
     * owner's agents are reachable (the repository methods have no user filter — without this check
     * the bindings of another user's agent would leak).
     */
    private UUID requireOwnedAgent(String agentId) {
        UUID id = PlatformToolsSupport.parseUuid(agentId, "agentId");
        PlatformToolsSupport.requireNotSelf(id);
        PlatformToolsSupport.ownedAgent(agentRepository, id);
        return id;
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static <E extends Enum<E>> E requireEnum(Class<E> type, String value, String field) {
        return PlatformToolsSupport.parseEnum(type, PlatformToolsSupport.requireText(value, field), field);
    }

    /** A quota limit is mandatory — a null (absent) primitive would otherwise 500 inside reflection. */
    private static long requireLimit(Long limitAmount) {
        if (limitAmount == null) {
            throw new ConnectorException("Parameter 'limitAmount' is required");
        }
        return limitAmount;
    }

    /** The quota must belong to the guarded provider: a resource quota has no provider and is not a tool's. */
    private UsageQuota requireQuotaOfProvider(UUID providerId, String quotaId) {
        UsageQuota quota = PlatformToolsSupport.domain(
                () -> usageQuotaService.quota(PlatformToolsSupport.parseUuid(quotaId, "quotaId")));
        if (!providerId.equals(quota.getProviderId())) {
            throw new ConnectorException("Quota not found");
        }
        return quota;
    }

    private static <E extends Enum<E>> E optionalEnum(Class<E> type, String value, String field) {
        return PlatformToolsSupport.blankToNull(value) == null ? null
                : PlatformToolsSupport.parseEnum(type, value, field);
    }

    /** Converts the LLM-facing {@code Map<String, List<String>>} into the domain's keyed-by-enum map. */
    private static Map<LlmPurpose, List<String>> toPurposePriority(Map<String, List<String>> purposePriority) {
        if (purposePriority == null) {
            return null;
        }
        Map<LlmPurpose, List<String>> result = new LinkedHashMap<>();
        purposePriority.forEach((key, models) -> result.put(
                PlatformToolsSupport.parseEnum(LlmPurpose.class, key, "purposePriority"), models));
        return result;
    }

    private LlmProviderBrief toBrief(LlmProvider p) {
        return new LlmProviderBrief(p.getId().toString(), p.getName(), p.getProviderType().name(),
                p.getBaseUrl(), p.getApiKeyMask(), p.isEnabled(),
                AgentTimestamps.utc(p.getModelsRefreshedAt()));
    }

    private LlmProviderDetail toDetail(LlmProvider p) {
        return new LlmProviderDetail(p.getId().toString(), p.getName(), p.getProviderType().name(),
                p.getBaseUrl(), p.getApiKeyMask(), p.isEnabled(),
                AgentTimestamps.utc(p.getModelsRefreshedAt()),
                toPurposeNames(p.getPurposePriority()), p.getExtraBody(),
                p.getMediaTransport() != null ? p.getMediaTransport().name() : null);
    }

    private static Map<String, List<String>> toPurposeNames(Map<LlmPurpose, List<String>> purposePriority) {
        if (purposePriority == null) {
            return null;
        }
        return purposePriority.entrySet().stream().collect(Collectors.toMap(
                e -> e.getKey().name(), Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }

    /** The provider's models, filtered by an optional case-insensitive substring over the model name
     *  and the (nullable) display name, then capped at {@code MAX_LISTING}. The cap applies to the
     *  filtered set — a search can reach models past the first hundred of the full registry. */
    private LlmProviderModelList listModels(UUID providerId, String search) {
        String needle = search == null ? null : search.toLowerCase(Locale.ROOT);
        var capped = PlatformToolsSupport.cap(llmProviderModelRepository
                .findAllByLlmProviderIdOrderByModel(providerId).stream()
                .filter(m -> needle == null
                        || m.getModel().toLowerCase(Locale.ROOT).contains(needle)
                        || (m.getDisplayName() != null
                        && m.getDisplayName().toLowerCase(Locale.ROOT).contains(needle)))
                .limit(PlatformToolsSupport.MAX_LISTING + 1)
                .map(this::toModel)
                .toList());
        return new LlmProviderModelList(capped.items(), capped.truncated());
    }

    private LlmProviderModel toModel(ru.agimate.controlapi.database.entities.LlmProviderModel m) {
        return new LlmProviderModel(m.getId().toString(), m.getModel(), m.getDisplayName(),
                m.getContextWindow(), m.getMaxOutputTokens(), m.getInputModalities(),
                m.getOutputModalities(), m.getStatus().name(), m.getExtraBody());
    }

    private LlmProviderCatalogEntry toCatalogEntry(
            ru.agimate.controlapi.database.entities.LlmProviderCatalogEntry e) {
        return new LlmProviderCatalogEntry(e.getCode(), e.getName(), e.getDescription(),
                e.getProviderType().name(), e.getBaseUrl(),
                e.getMediaTransport() != null ? e.getMediaTransport().name() : null,
                toPurposeNames(e.getPurposePriority()), e.getApiKeyUrl(), e.getExtraBody(),
                e.isEnabled());
    }

    private UsageQuotaItem toQuotaItem(UsageQuota q) {
        return new UsageQuotaItem(q.getId().toString(), q.getWindow().name(), q.getMetric().name(),
                q.getLimitAmount());
    }

    /** The effective configuration the agent's source implies, with its inactive own rows kept. */
    private List<AgentLlmBinding> effectiveBindings(Agent agent) {
        boolean platform = agent.getLlmSource() == LlmSource.PLATFORM;
        List<AgentLlmBinding> result = new ArrayList<>();
        if (platform) {
            boolean generic = agent.getType() == AgentType.GENERIC;
            List<PlatformLlm> rows = platformLlmRepository.findAllByOrderByPurposeAscPriorityAsc();
            Map<UUID, LlmProvider> providersById = llmProviderRepository.findAllByIdIn(
                            rows.stream().map(PlatformLlm::getLlmProviderId).distinct().toList()).stream()
                    .collect(Collectors.toMap(LlmProvider::getId, Function.identity()));
            for (PlatformLlm row : rows) {
                if (!generic && !row.getPurpose().isMedia()) {
                    continue;
                }
                LlmProvider provider = providersById.get(row.getLlmProviderId());
                result.add(new AgentLlmBinding(row.getPurpose().name(), row.getPriority(), null,
                        provider != null ? provider.getName() : null, row.getModel(),
                        true, "PLATFORM"));
            }
        }
        result.addAll(toAgentLlmBindings(
                agentLlmRepository.findAllByAgentIdOrderByPurposeAscPriorityAsc(agent.getId()), !platform));
        result.sort(Comparator.comparing((AgentLlmBinding b) -> LlmPurpose.valueOf(b.purpose()))
                .thenComparing(b -> "PLATFORM".equals(b.source()) ? 0 : 1)
                .thenComparingInt(AgentLlmBinding::priority));
        return result;
    }

    private List<AgentLlmBinding> toAgentLlmBindings(List<AgentLlm> bindings, boolean active) {
        if (bindings.isEmpty()) {
            return List.of();
        }
        Map<UUID, LlmProvider> providersById = llmProviderRepository
                .findAllByIdIn(bindings.stream().map(AgentLlm::getLlmProviderId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(LlmProvider::getId, Function.identity()));
        return bindings.stream().map(b -> toAgentLlmBinding(b, providersById, active)).toList();
    }

    private static AgentLlmBinding toAgentLlmBinding(AgentLlm binding, Map<UUID, LlmProvider> providersById,
                                                     boolean active) {
        LlmProvider provider = providersById.get(binding.getLlmProviderId());
        return new AgentLlmBinding(binding.getPurpose().name(), binding.getPriority(),
                binding.getLlmProviderId().toString(),
                provider != null ? provider.getName() : null, binding.getModel(), active, "USER");
    }

    private LlmUsageItem toUsageItem(LlmUsageSnapshot s) {
        List<LlmUsageWindow> windows = s.windows().stream()
                .map(w -> new LlmUsageWindow(w.window().name(), w.windowStart().toString(),
                        w.points(), w.tokens(), w.requests(),
                        w.quotas().stream()
                                .map(q -> new LlmUsageQuota(q.metric().name(), q.limitAmount(),
                                        q.remaining()))
                                .toList()))
                .toList();
        return new LlmUsageItem(
                s.llmProviderId() != null ? s.llmProviderId().toString() : null,
                s.providerName(), s.source(), windows);
    }
}
