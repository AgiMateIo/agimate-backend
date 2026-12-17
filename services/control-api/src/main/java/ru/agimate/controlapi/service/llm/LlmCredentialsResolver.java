package ru.agimate.controlapi.service.llm;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.AgentLlm;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.LlmProviderModel;
import ru.agimate.controlapi.database.entities.PlatformLlm;
import ru.agimate.controlapi.database.enums.LlmProviderModelStatus;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.LlmSource;
import ru.agimate.controlapi.database.projections.AgentLlmAccess;
import ru.agimate.controlapi.database.projections.LlmModelRow;
import ru.agimate.controlapi.database.repositories.AgentLlmRepository;
import ru.agimate.controlapi.database.repositories.AgentRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderModelRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.PlatformLlmRepository;
import ru.agimate.controlapi.service.LlmProviderService;
import ru.agimate.controlapi.service.usage.plan.PlanQuotaEnforcer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The single pipeline for issuing LLM credentials: the plan check → chain resolution → eligibility →
 * key decryption → the {@code extra_body} deep merge. Consumers are the worker's gRPC path
 * ({@code GetLlmCredentials}), the connector's media path and the platform's routines — all through
 * {@link #resolveFor}, so the paths cannot drift apart on the limit and extra_body.
 *
 * <p>A purpose holds an ordered chain of bindings ({@code agent_llms.priority} or
 * {@code platform_llms.priority}) and the resolver takes the first <em>eligible</em> one — an
 * ineligible binding never stops the call while a later one is usable
 * (docs/decisions/agent-llm-purpose-chain.md). Only a rejection known before the provider is
 * contacted skips a binding: a disabled provider, an {@code UNAVAILABLE} model, or a model that
 * cannot do the purpose's modality. A failed call is not retried on the next binding — it may
 * already have been paid for.
 *
 * <p>The agent's source decides the chain, and the chains never mix
 * (docs/decisions/platform-llm-purposes-and-agent-source.md): {@code PLATFORM} resolves only
 * {@code platform_llms}, {@code BYOK} only the agent's own bindings and the purpose lists of its chat
 * providers. A BYOK agent with no CHAT binding is a configured state that answers a clear refusal,
 * not a reason to fall back.
 *
 * <p>The chain is planned first and its registry rows are then read in one batch query for the union
 * of enabled-provider pairs (see {@link #loadRows}); the chain itself is rebuilt on every call, with
 * no cache. Each entry point runs in one read-only transaction, so the chain's reads share a
 * connection and {@link PlanQuotaEnforcer} joins it. {@code noRollbackFor}: an exhausted plan is
 * expected control flow, not a database failure, and would otherwise mark that transaction
 * rollback-only. The key is decrypted at call time and leaves only inside the return value — the
 * caller must not persist it (into DBOS checkpoints included).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LlmCredentialsResolver {

    private final AgentRepository agentRepository;
    private final AgentLlmRepository agentLlmRepository;
    private final PlatformLlmRepository platformLlmRepository;
    private final LlmProviderRepository llmProviderRepository;
    private final LlmProviderModelRepository llmProviderModelRepository;
    private final LlmProviderService llmProviderService;
    private final PlanQuotaEnforcer planEnforcer;

    /**
     * Ceiling on the registry's output limit. The registry keeps what the listing's top hoster allows
     * (up to hundreds of thousands of tokens), and asking for that much makes a stricter hoster refuse
     * the request or the router skip it; a longer answer is an explicit extra_body away.
     */
    static final int MAX_TOKENS_CAP = 32_768;

    /** The modality value in the registry ({@code architecture.input/output_modalities} of /models). */
    private static final String IMAGE_MODALITY = "image";

    /**
     * The resolution's result. {@code extraBody} is the final deep merge of the registry defaults
     * ({@link #registryDefaults}, text purposes only), the provider-level one and the per-model one,
     * each level winning over the one below (see {@link ExtraBodyMerge}); an empty map means no extra
     * fields. The modalities come from the model's registry row ({@code llm_provider_models}, with the
     * {@code llm_model_defaults} fallback merged in at write time); an empty list means the model is
     * unknown to the registry — «not declared», never «cannot». {@code modelMetadata} is that row's raw
     * listing entry, in the provider's own shape: only a transport built for that provider may read it,
     * and only it knows what the shape means. It is loaded for the single picked model of a media
     * purpose and is always empty for text purposes ({@code CHAT}/{@code ROUTINE}), which never read it.
     *
     * @param platformFallback {@code true} — the agent is on the platform source, so the platform pays
     */
    public record ResolvedLlm(
            LlmProvider provider,
            String model,
            String apiKey,
            Map<String, Object> extraBody,
            List<String> inputModalities,
            List<String> outputModalities,
            Map<String, Object> modelMetadata,
            boolean platformFallback) {
    }

    /**
     * Resolves the purpose for a caller that carries no owner: the plan check uses the agent's own
     * {@code user_id}, read together with its payment source.
     */
    @Transactional(readOnly = true, noRollbackFor = QuotaExceededException.class)
    public ResolvedLlm resolveFor(UUID agentId, LlmPurpose purpose) {
        AgentLlmAccess access = agentRepository.findAccessById(agentId)
                .orElseThrow(() -> new NotFoundStatusException("Agent not found: " + agentId));
        return resolve(agentId, access.userId(), purpose, access.llmSource());
    }

    /**
     * The model of a purpose — the first eligible binding of its chain. The chain is rebuilt before
     * every call, so a model may change mid-run when the current binding stops being eligible; that is
     * accepted, a dead binding being worse than a cold prompt cache.
     *
     * @throws QuotaExceededException       the user's plan is exhausted before the chain; the text
     *                                      reaches the user verbatim
     * @throws LlmProviderDisabledException every candidate's provider is disabled
     * @throws NoCapableModelException      media: nothing eligible (its text is shown to the agent)
     * @throws NotFoundStatusException      CHAT/ROUTINE: nothing eligible (the worker shows its own text)
     */
    @Transactional(readOnly = true, noRollbackFor = QuotaExceededException.class)
    public ResolvedLlm resolveFor(UUID agentId, UUID userId, LlmPurpose purpose) {
        AgentLlmAccess access = agentRepository.findAccessById(agentId)
                .orElseThrow(() -> new NotFoundStatusException("Agent not found"));
        return resolve(agentId, userId, purpose, access.llmSource());
    }

    private ResolvedLlm resolve(UUID agentId, UUID userId, LlmPurpose purpose, LlmSource source) {
        // The platform pays for the whole purpose chain, so the user's plan is checked once, before
        // any candidate: an exhausted plan fails the whole call, not one binding. BYOK never checks
        // it — the agent's own keys are not the platform's budget.
        if (source == LlmSource.PLATFORM) {
            planEnforcer.checkLlm(userId, purpose);
        }
        Chain chain = chainFor(agentId, source, purpose);
        Map<ModelKey, LlmModelRow> rows = loadRows(chain);
        Pick pick = firstEligible(chain, rows, purpose, agentId, source);
        return toResolved(pick, purpose, source);
    }

    // ---- the chain -------------------------------------------------------------------------

    /** Candidates in the order they are tried plus the provider-level reasons collected on the way. */
    private record Chain(List<Candidate> candidates, List<String> misses) {
    }

    /** A model to try before its registry row is attached from the batch lookup. */
    private record Candidate(LlmProvider provider, String model) {
    }

    /** The picked candidate with its registry row (absent when the model is unknown to the registry). */
    private record Pick(LlmProvider provider, String model, LlmModelRow row) {
    }

    /** Registry rows are unique per (provider, model); models collide across providers. */
    private record ModelKey(UUID providerId, String model) {
    }

    /**
     * The source, not the presence of bindings, decides the chain. {@code PLATFORM} reads only the
     * platform chains; {@code BYOK} reads only the agent's own bindings and its chat providers'
     * purpose lists. The two never mix.
     */
    private Chain chainFor(UUID agentId, LlmSource source, LlmPurpose purpose) {
        return source == LlmSource.PLATFORM
                ? platformChain(purpose)
                : byokChain(agentId, purpose);
    }

    /**
     * Platform chains, one per purpose. {@code ROUTINE} falls back to {@code CHAT}, exactly as an
     * agent's own ROUTINE does; media uses the purpose's own chain and nothing else.
     */
    private Chain platformChain(LlmPurpose purpose) {
        if (purpose == LlmPurpose.ROUTINE) {
            List<PlatformLlm> routineRows = platformRows(LlmPurpose.ROUTINE);
            List<PlatformLlm> chatRows = platformRows(LlmPurpose.CHAT);
            // One provider read serves both chains; routine candidates stay before chat candidates.
            Map<UUID, LlmProvider> providers =
                    providersById(providerIds(concat(routineRows, chatRows)));
            Chain routine = platformCandidates(routineRows, LlmPurpose.ROUTINE, providers);
            Chain chat = platformCandidates(chatRows, LlmPurpose.CHAT, providers);
            return new Chain(concat(routine.candidates(), chat.candidates()),
                    concat(routine.misses(), chat.misses()));
        }
        List<PlatformLlm> rows = platformRows(purpose);
        Map<UUID, LlmProvider> providers = providersById(providerIds(rows));
        return platformCandidates(rows, purpose, providers);
    }

    private List<PlatformLlm> platformRows(LlmPurpose purpose) {
        return platformLlmRepository.findAllByPurposeOrderByPriorityAsc(purpose);
    }

    private static List<UUID> providerIds(List<PlatformLlm> rows) {
        return rows.stream().map(PlatformLlm::getLlmProviderId).toList();
    }

    /** The platform purpose's rows, each paired with its provider; registry rows come in the batch. */
    private Chain platformCandidates(List<PlatformLlm> rows, LlmPurpose purpose,
                                     Map<UUID, LlmProvider> providersById) {
        if (rows.isEmpty()) {
            return new Chain(List.of(), List.of("the platform declares no " + purpose + " models"));
        }
        List<Candidate> candidates = new ArrayList<>(rows.size());
        for (PlatformLlm row : rows) {
            LlmProvider provider = providersById.get(row.getLlmProviderId());
            if (provider == null) {
                continue;
            }
            candidates.add(new Candidate(provider, row.getModel()));
        }
        return new Chain(candidates, List.of());
    }

    private Chain byokChain(UUID agentId, LlmPurpose purpose) {
        Map<LlmPurpose, List<AgentLlm>> bindings = bindingsByPurpose(agentId);
        List<AgentLlm> explicit = bindings.getOrDefault(purpose, List.of());
        if (!explicit.isEmpty()) {
            return new Chain(explicitCandidates(explicit, providersOfBindings(explicit)), List.of());
        }
        return switch (purpose) {
            case CHAT -> new Chain(List.of(),
                    List.of("the agent runs on BYOK and has no CHAT binding"));
            case ROUTINE -> byokRoutineChain(bindings);
            default -> byokMediaChain(bindings, purpose);
        };
    }

    /** All of the agent's bindings in one read, split by purpose in memory; priority order is kept. */
    private Map<LlmPurpose, List<AgentLlm>> bindingsByPurpose(UUID agentId) {
        return agentLlmRepository.findAllByAgentIdOrderByPurposeAscPriorityAsc(agentId).stream()
                .collect(Collectors.groupingBy(AgentLlm::getPurpose));
    }

    private Chain byokRoutineChain(Map<LlmPurpose, List<AgentLlm>> bindings) {
        List<AgentLlm> chatBindings = bindings.getOrDefault(LlmPurpose.CHAT, List.of());
        Map<UUID, LlmProvider> providers = providersOfBindings(chatBindings);
        Chain lists = providerLists(chatProviders(chatBindings, providers), LlmPurpose.ROUTINE);
        // The chore falls back to the model the agent already talks through — the platform is not
        // appended behind an agent that brought its own keys.
        Chain chat = new Chain(explicitCandidates(chatBindings, providers), List.of());
        return new Chain(concat(lists.candidates(), chat.candidates()),
                concat(lists.misses(), chat.misses()));
    }

    private Chain byokMediaChain(Map<LlmPurpose, List<AgentLlm>> bindings, LlmPurpose purpose) {
        List<AgentLlm> chatBindings = bindings.getOrDefault(LlmPurpose.CHAT, List.of());
        Map<UUID, LlmProvider> providers = providersOfBindings(chatBindings);
        return providerLists(chatProviders(chatBindings, providers), purpose);
    }

    /**
     * The providers of the agent's chat chain, enabled and in binding order. No chat bindings means no
     * chat providers: under BYOK the platform never steps in.
     */
    private static List<LlmProvider> chatProviders(List<AgentLlm> chatBindings,
                                                   Map<UUID, LlmProvider> providersById) {
        return chatBindings.stream()
                .map(AgentLlm::getLlmProviderId)
                .distinct()
                .map(providersById::get)
                .filter(Objects::nonNull)
                .filter(LlmProvider::isEnabled)
                .toList();
    }

    /**
     * The declared purpose lists of the providers, in order. A missing key is a gap and the next
     * provider continues; an empty list is an explicit «off» on that provider — it drops it from the
     * chain, so one provider's {@code []} cannot close the purpose on the next one.
     */
    private Chain providerLists(List<LlmProvider> providers, LlmPurpose purpose) {
        List<Candidate> candidates = new ArrayList<>();
        List<String> misses = new ArrayList<>();
        for (LlmProvider provider : providers) {
            Optional<List<String>> declared = provider.modelsFor(purpose);
            if (declared.isEmpty() || declared.get().isEmpty()) {
                misses.add(miss(provider, purpose));
                continue;
            }
            for (String model : declared.get()) {
                candidates.add(new Candidate(provider, model));
            }
        }
        return new Chain(candidates, misses);
    }

    /** The bound models in binding order; each binding names one model and its provider. */
    private List<Candidate> explicitCandidates(List<AgentLlm> bindings,
                                               Map<UUID, LlmProvider> providersById) {
        List<Candidate> result = new ArrayList<>(bindings.size());
        for (AgentLlm binding : bindings) {
            LlmProvider provider = providersById.get(binding.getLlmProviderId());
            if (provider == null) {
                continue;
            }
            result.add(new Candidate(provider, binding.getModel()));
        }
        return result;
    }

    private Map<UUID, LlmProvider> providersOfBindings(List<AgentLlm> bindings) {
        return providersById(bindings.stream().map(AgentLlm::getLlmProviderId).toList());
    }

    private Map<UUID, LlmProvider> providersById(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return llmProviderRepository.findAllByIdIn(ids.stream().distinct().toList()).stream()
                .collect(Collectors.toMap(LlmProvider::getId, Function.identity()));
    }

    /**
     * One batch read for every enabled-provider model the chain can ask for. A disabled provider's
     * row would be discarded by eligibility anyway, so its pairs are neither requested nor attached.
     * Models collide across providers, hence the pair key.
     */
    private Map<ModelKey, LlmModelRow> loadRows(Chain chain) {
        Set<ModelKey> keys = chain.candidates().stream()
                .filter(candidate -> candidate.provider().isEnabled())
                .map(candidate -> new ModelKey(candidate.provider().getId(), candidate.model()))
                .collect(Collectors.toSet());
        if (keys.isEmpty()) {
            return Map.of();
        }
        List<UUID> providerIds = keys.stream().map(ModelKey::providerId).distinct().toList();
        List<String> models = keys.stream().map(ModelKey::model).distinct().toList();
        return llmProviderModelRepository.findRowsForCandidates(providerIds, models).stream()
                .collect(Collectors.toMap(
                        row -> new ModelKey(row.llmProviderId(), row.model()),
                        Function.identity()));
    }

    // ---- eligibility -----------------------------------------------------------------------

    /**
     * Walks the chain and returns the first candidate that may be called. The type of the refusal
     * names the common cause, because the worker turns the gRPC status into what the human sees:
     * all providers off → {@code FAILED_PRECONDITION}, everything else → the media text or
     * {@code NOT_FOUND}.
     */
    private Pick firstEligible(Chain chain, Map<ModelKey, LlmModelRow> rows, LlmPurpose purpose,
                               UUID agentId, LlmSource source) {
        List<String> reasons = new ArrayList<>(chain.misses());
        int disabled = 0;
        List<Candidate> candidates = chain.candidates();
        for (Candidate candidate : candidates) {
            LlmProvider provider = candidate.provider();
            if (!provider.isEnabled()) {
                reasons.add("provider '" + provider.getName() + "' is disabled");
                disabled++;
                continue;
            }
            LlmModelRow row = rows.get(new ModelKey(provider.getId(), candidate.model()));
            if (isGone(row)) {
                reasons.add("model '" + candidate.model() + "' of provider '" + provider.getName()
                        + "' is no longer listed");
                continue;
            }
            if (!supportsPurpose(row, purpose)) {
                reasons.add(modalityMiss(candidate, row, purpose));
                continue;
            }
            return new Pick(provider, candidate.model(), row);
        }

        if (!candidates.isEmpty() && disabled == candidates.size()) {
            String names = candidates.stream().map(c -> "'" + c.provider().getName() + "'")
                    .distinct().collect(Collectors.joining(", "));
            throw new LlmProviderDisabledException(
                    "All providers of the " + purpose + " chain are disabled: " + names);
        }
        throw refusal(purpose, reasons, agentId, source);
    }

    private RuntimeException refusal(LlmPurpose purpose, List<String> reasons, UUID agentId,
                                     LlmSource source) {
        String detail = reasons.isEmpty()
                ? "no binding is configured for " + purpose + " and no provider declares a model for it"
                : String.join("; ", reasons);
        if (!purpose.isText()) {
            String advice = source == LlmSource.BYOK
                    ? " Bind a " + purpose + " model to this agent or add one to the provider's "
                    + purpose + " list. Or switch the agent to the platform model source."
                    : " The platform admin must add a " + purpose + " model to the platform chain.";
            return new NoCapableModelException(
                    "No " + purpose + " model available: " + detail + "." + advice);
        }
        // The worker replaces the text of NOT_FOUND with its own «no model» template; the chain is
        // what an operator needs to read.
        log.warn("No {} model for agent {}: {}", purpose, agentId, detail);
        return new NotFoundStatusException("No " + purpose + " model available: " + detail);
    }

    /** Known to the registry and gone from the provider's last listing. A model it never saw is not «gone». */
    private static boolean isGone(LlmModelRow row) {
        return row != null && row.status() == LlmProviderModelStatus.UNAVAILABLE;
    }

    /**
     * The purpose's modality against the model's declared one. An empty list means «not declared»,
     * never «cannot»: a model configured before the first discovery stays usable.
     */
    private static boolean supportsPurpose(LlmModelRow row, LlmPurpose purpose) {
        List<String> declared = declaredModality(row, purpose);
        return declared == null || declared.isEmpty() || declared.contains(IMAGE_MODALITY);
    }

    private static String modalityMiss(Candidate candidate, LlmModelRow row, LlmPurpose purpose) {
        boolean generating = purpose == LlmPurpose.IMAGE;
        return "model '" + candidate.model() + "' of provider '" + candidate.provider().getName()
                + "' cannot " + (generating ? "generate" : "accept") + " images: it declares "
                + (generating ? "output" : "input") + " modalities "
                + declaredModality(row, purpose);
    }

    private static List<String> declaredModality(LlmModelRow row, LlmPurpose purpose) {
        if (row == null) {
            return null;
        }
        return switch (purpose) {
            case IMAGE -> row.outputModalities();
            case VISION -> row.inputModalities();
            default -> null;
        };
    }

    /** Why this provider cannot serve the purpose — user-facing text, not a log line. */
    private static String miss(LlmProvider provider, LlmPurpose purpose) {
        Optional<List<String>> declared = provider.modelsFor(purpose);
        if (declared.isEmpty()) {
            return "provider '" + provider.getName() + "' has no models configured for " + purpose;
        }
        if (declared.get().isEmpty()) {
            return purpose + " is switched off on provider '" + provider.getName() + "' (empty list)";
        }
        return "all " + purpose + " models of provider '" + provider.getName()
                + "' are unavailable: " + declared.get();
    }

    // ---- finalisation ----------------------------------------------------------------------

    /**
     * Finalisation: key decryption plus the extra_body merge and the modalities of the picked row.
     */
    private ResolvedLlm toResolved(Pick pick, LlmPurpose purpose, LlmSource source) {
        LlmProvider provider = pick.provider();
        String apiKey = llmProviderService.decryptApiKey(provider);
        LlmModelRow row = pick.row();
        // The registry defaults belong to chat/completions only: an images or audio endpoint rejects them.
        Map<String, Object> defaults = purpose.isText() ? registryDefaults(row) : Map.of();
        Map<String, Object> extraBody = ExtraBodyMerge.merge(
                ExtraBodyMerge.merge(defaults, provider.getExtraBody()),
                row != null ? row.extraBody() : null);
        Map<String, Object> metadata = purpose.isText()
                ? Map.of() : mediaMetadata(provider.getId(), pick.model(), row);
        return new ResolvedLlm(provider, pick.model(), apiKey, extraBody,
                modalities(row == null ? null : row.inputModalities()),
                modalities(row == null ? null : row.outputModalities()),
                metadata, source == LlmSource.PLATFORM);
    }

    /**
     * Only a media-endpoint transport reads the raw listing entry, so only a media resolution loads
     * it — for the single picked model, never for the losers of the chain.
     */
    private Map<String, Object> mediaMetadata(UUID providerId, String model, LlmModelRow row) {
        if (row == null) {
            return Map.of();
        }
        LlmProviderModel fullRow = llmProviderModelRepository
                .findByLlmProviderIdAndModel(providerId, model).orElse(null);
        return fullRow == null || fullRow.getRawMetadata() == null
                ? Map.of() : fullRow.getRawMetadata();
    }

    /**
     * The request fields the registry can vouch for, laid under both extra_body levels. Without an
     * output limit the hoster applies its own default, and a reasoning model can spend a small one on
     * thinking alone and end with {@code length} before a word of the answer. Half of the context
     * window is left to the input: the prompt size is unknown here, and a hoster that checks
     * {@code prompt + max_tokens} against the window refuses the whole request. The key follows
     * {@code supported_parameters}, since OpenAI's reasoning models reject {@code max_tokens}; an
     * unknown list sends nothing rather than guess.
     */
    static Map<String, Object> registryDefaults(LlmModelRow row) {
        if (row == null || row.maxOutputTokens() == null || row.supportedParameters() == null) {
            return Map.of();
        }
        int limit = Math.min(row.maxOutputTokens(), MAX_TOKENS_CAP);
        if (row.contextWindow() != null) {
            limit = Math.min(limit, row.contextWindow() / 2);
        }
        if (limit <= 0) {
            return Map.of();
        }
        List<String> supported = row.supportedParameters();
        if (supported.contains("max_tokens")) {
            return Map.of("max_tokens", limit);
        }
        if (supported.contains("max_completion_tokens")) {
            return Map.of("max_completion_tokens", limit);
        }
        return Map.of();
    }

    /** An absent registry row or an absent field are the same thing for the caller: nothing declared. */
    private static List<String> modalities(List<String> declared) {
        return declared == null ? List.of() : List.copyOf(declared);
    }

    private static <T> List<T> concat(List<T> first, List<T> second) {
        if (second.isEmpty()) {
            return first;
        }
        List<T> result = new ArrayList<>(first.size() + second.size());
        result.addAll(first);
        result.addAll(second);
        return result;
    }
}
