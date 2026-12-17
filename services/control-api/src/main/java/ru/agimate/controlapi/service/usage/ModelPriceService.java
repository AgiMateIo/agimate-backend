package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.controller.manage.dto.usage.ModelPriceResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateModelPriceRequest;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.LlmProviderModel;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.LlmProviderModelRepository;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.service.SystemSkillBootstrap;
import ru.agimate.controlapi.service.llm.discovery.PricingParser;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The operator's price sheet: which points a platform model costs, where each number came from, and
 * the hand-entered override. Only platform providers are in scope — a user's BYOK spend is the user's
 * own money, and an operator edit there would quietly change that user's plan math.
 *
 * <p>A price belongs to the (provider, model) row, not to the model id: the provider's own row wins
 * over the curated defaults, so an edit anywhere else would be invisible wherever the provider
 * reports a price.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ModelPriceService {

    private final LlmProviderModelRepository providerModelRepository;
    private final LlmProviderRepository providerRepository;
    private final LlmPricer pricer;

    public Page<ModelPriceResponse> list(UUID providerId, String search, Pageable pageable) {
        List<LlmProvider> platformProviders = providerId == null
                ? providerRepository.findAllByUserIdOrderByCreatedAtDesc(SystemSkillBootstrap.SYSTEM_USER_ID)
                : List.of(requirePlatformProvider(providerId));
        if (platformProviders.isEmpty()) {
            return Page.empty(pageable);
        }
        List<UUID> providerIds = platformProviders.stream().map(LlmProvider::getId).toList();
        // Containing("") matches every model, which keeps one repository method for both filters.
        String filter = search == null ? "" : search.trim();
        Page<LlmProviderModel> page = providerModelRepository
                .findAllByLlmProviderIdInAndModelContainingIgnoreCase(providerIds, filter, pageable);
        if (page.isEmpty()) {
            return Page.empty(pageable);
        }
        Map<UUID, LlmProvider> providers = platformProviders.stream()
                .collect(Collectors.toMap(LlmProvider::getId, Function.identity()));
        Map<UUID, LlmPriceDetail> prices = pricer.detailsFor(page.getContent());
        return page.map(model -> toResponse(model, providers.get(model.getLlmProviderId()),
                prices.get(model.getId())));
    }

    /** Replaces the row's hand-entered prices entirely; a null field inherits instead of pricing. */
    @Transactional
    public ModelPriceResponse update(UUID providerId, UUID modelRowId, UpdateModelPriceRequest request) {
        if (request.inputPointsPerMtok() == null && request.outputPointsPerMtok() == null
                && request.cacheReadPointsPerMtok() == null
                && request.cacheWritePointsPerMtok() == null && request.callPoints() == null) {
            throw new BadRequestStatusException(
                    "At least one price is required; reset restores the provider's own prices");
        }
        LlmProviderModel row = rowIdIn(providerId, modelRowId);
        LlmProvider provider = requirePlatformProvider(row.getLlmProviderId());
        row.setInputPointsPerMtok(request.inputPointsPerMtok());
        row.setOutputPointsPerMtok(request.outputPointsPerMtok());
        row.setCacheReadPointsPerMtok(request.cacheReadPointsPerMtok());
        row.setCacheWritePointsPerMtok(request.cacheWritePointsPerMtok());
        row.setCallPoints(request.callPoints());
        row.setPriceOrigin(PriceOrigin.MANUAL);
        providerModelRepository.save(row);
        return toResponse(row, provider);
    }

    /**
     * Back to what discovery would write, without a network call: the provider's prices are re-read
     * from the stored listing ({@code raw_metadata}), and a field it never priced stays null for the
     * curated defaults to fill.
     */
    @Transactional
    public ModelPriceResponse reset(UUID providerId, UUID modelRowId) {
        LlmProviderModel row = rowIdIn(providerId, modelRowId);
        LlmProvider provider = requirePlatformProvider(row.getLlmProviderId());
        Optional<PricingParser.PriceRates> rates = PricingParser.parse(row.getRawMetadata());
        row.setInputPointsPerMtok(rates.map(PricingParser.PriceRates::inputPointsPerMtok).orElse(null));
        row.setOutputPointsPerMtok(rates.map(PricingParser.PriceRates::outputPointsPerMtok).orElse(null));
        row.setCacheReadPointsPerMtok(rates.map(PricingParser.PriceRates::cacheReadPointsPerMtok).orElse(null));
        row.setCacheWritePointsPerMtok(rates.map(PricingParser.PriceRates::cacheWritePointsPerMtok).orElse(null));
        row.setCallPoints(rates.map(PricingParser.PriceRates::callPoints).orElse(null));
        row.setPriceOrigin(rates.isPresent() ? PriceOrigin.PROVIDER : null);
        providerModelRepository.save(row);
        return toResponse(row, provider);
    }

    private LlmProviderModel require(UUID modelRowId) {
        return providerModelRepository.findById(modelRowId)
                .orElseThrow(() -> new NotFoundStatusException("Model not found: " + modelRowId));
    }

    /** The path's provider must own the row — a row cannot be edited under someone else's provider. */
    private LlmProviderModel rowIdIn(UUID providerId, UUID modelRowId) {
        LlmProviderModel row = require(modelRowId);
        if (!row.getLlmProviderId().equals(providerId)) {
            throw new NotFoundStatusException("Model " + modelRowId + " of provider " + providerId
                    + " not found");
        }
        return row;
    }

    /** A user-owned provider is not the operator's price sheet; it answers 404 like a missing one. */
    private LlmProvider requirePlatformProvider(UUID providerId) {
        return providerRepository.findById(providerId)
                .filter(provider -> SystemSkillBootstrap.SYSTEM_USER_ID.equals(provider.getUserId()))
                .orElseThrow(() -> new NotFoundStatusException(
                        "Platform LLM provider not found: " + providerId));
    }

    private ModelPriceResponse toResponse(LlmProviderModel row, LlmProvider provider,
                                          LlmPriceDetail price) {
        return ModelPriceResponse.from(row, provider == null ? null : provider.getName(), price);
    }

    private ModelPriceResponse toResponse(LlmProviderModel row, LlmProvider provider) {
        return toResponse(row, provider,
                pricer.detail(row.getLlmProviderId(), row.getModel()));
    }
}
