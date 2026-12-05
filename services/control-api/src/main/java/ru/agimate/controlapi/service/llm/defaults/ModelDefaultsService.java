package ru.agimate.controlapi.service.llm.defaults;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.controller.manage.dto.llm.CreateModelDefaultRequest;
import ru.agimate.controlapi.controller.manage.dto.llm.ModelDefaultResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.UpdateModelDefaultRequest;
import ru.agimate.controlapi.database.entities.LlmModelDefaults;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.LlmModelDefaultsRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The admin's view of the curated fallback ({@code llm_model_defaults}): the row a provider's own
 * registry is filled from when discovery reports nothing. An edited row is marked
 * {@code manual}, which makes {@link LlmModelDefaultsBootstrap} skip it whole — otherwise the
 * shipped snapshot would overwrite the edit on the next start.
 *
 * <p>A capability change reaches an existing provider row at the next {@code refresh-models}, where
 * the fallback is overlaid into the null fields; a price is read live by the pricer, so it applies
 * to the next call.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ModelDefaultsService {

    private final LlmModelDefaultsRepository repository;

    /** The shipped snapshot, parsed once — the classpath file cannot change while the service runs. */
    private volatile Map<String, LlmModelDefaultsSeedEntry> shipped;

    public Page<ModelDefaultResponse> list(String search, Pageable pageable) {
        String filter = search == null ? "" : search.trim();
        return repository.findAllByModelContainingIgnoreCase(filter, pageable)
                .map(row -> ModelDefaultResponse.from(row, shipped().containsKey(row.getModel())));
    }

    @Transactional
    public ModelDefaultResponse create(CreateModelDefaultRequest request) {
        repository.findByModel(request.model()).ifPresent(existing -> {
            throw new ConflictStatusException("Model already has a row: " + existing.getModel());
        });
        LlmModelDefaults row = LlmModelDefaults.builder()
                .model(request.model())
                .manual(true)
                .build();
        apply(row, request.displayName(), request.contextWindow(), request.maxOutputTokens(),
                request.inputModalities(), request.outputModalities(), request.supportedParameters(),
                request.inputPointsPerMtok(), request.outputPointsPerMtok(),
                request.cacheReadPointsPerMtok(), request.cacheWritePointsPerMtok(),
                request.callPoints());
        return save(row);
    }

    @Transactional
    public ModelDefaultResponse update(UUID rowId, UpdateModelDefaultRequest request) {
        LlmModelDefaults row = require(rowId);
        row.setManual(true);
        apply(row, request.displayName(), request.contextWindow(), request.maxOutputTokens(),
                request.inputModalities(), request.outputModalities(), request.supportedParameters(),
                request.inputPointsPerMtok(), request.outputPointsPerMtok(),
                request.cacheReadPointsPerMtok(), request.cacheWritePointsPerMtok(),
                request.callPoints());
        return save(row);
    }

    /**
     * Back to the shipped row: capabilities and prices as the snapshot carries them, and the manual
     * flag dropped, so the snapshot keeps maintaining it. A model the snapshot does not ship has
     * nothing to restore — deleting such a row is the only way back.
     */
    @Transactional
    public ModelDefaultResponse reset(UUID rowId) {
        LlmModelDefaults row = require(rowId);
        LlmModelDefaultsSeedEntry entry = shipped().get(row.getModel());
        if (entry == null) {
            throw new NotFoundStatusException(
                    "The model is not in the shipped snapshot: " + row.getModel());
        }
        // The seed path leaves MANUAL prices alone on purpose; a reset must let the snapshot win
        // outright, so the hand-set prices are dropped before the row is applied.
        row.setPriceOrigin(null);
        row.setInputPointsPerMtok(null);
        row.setOutputPointsPerMtok(null);
        row.setCacheReadPointsPerMtok(null);
        row.setCacheWritePointsPerMtok(null);
        row.setCallPoints(null);
        LlmModelDefaultsBootstrap.apply(row, entry);
        row.setManual(false);
        return save(row);
    }

    @Transactional
    public void delete(UUID rowId) {
        repository.delete(require(rowId));
    }

    private ModelDefaultResponse save(LlmModelDefaults row) {
        return ModelDefaultResponse.from(repository.save(row), shipped().containsKey(row.getModel()));
    }

    private LlmModelDefaults require(UUID rowId) {
        return repository.findById(rowId)
                .orElseThrow(() -> new NotFoundStatusException("Model default not found: " + rowId));
    }

    private Map<String, LlmModelDefaultsSeedEntry> shipped() {
        Map<String, LlmModelDefaultsSeedEntry> local = shipped;
        if (local == null) {
            synchronized (this) {
                local = shipped;
                if (local == null) {
                    local = LlmModelDefaultsSeed.load().stream()
                            .collect(Collectors.toMap(LlmModelDefaultsSeedEntry::model,
                                    Function.identity(), (a, b) -> a));
                    shipped = local;
                }
            }
        }
        return local;
    }

    /** The request replaces every field: two nullable faces of the same edit, create and update. */
    private static void apply(LlmModelDefaults row, String displayName, Integer contextWindow,
                              Integer maxOutputTokens, List<String> inputModalities,
                              List<String> outputModalities, List<String> supportedParameters,
                              BigDecimal input, BigDecimal output, BigDecimal cacheRead,
                              BigDecimal cacheWrite, BigDecimal call) {
        row.setDisplayName(displayName);
        row.setContextWindow(contextWindow);
        row.setMaxOutputTokens(maxOutputTokens);
        row.setInputModalities(inputModalities);
        row.setOutputModalities(outputModalities);
        row.setSupportedParameters(supportedParameters);
        row.setInputPointsPerMtok(input);
        row.setOutputPointsPerMtok(output);
        row.setCacheReadPointsPerMtok(cacheRead);
        row.setCacheWritePointsPerMtok(cacheWrite);
        row.setCallPoints(call);
        row.setPriceOrigin(anyPrice(input, output, cacheRead, cacheWrite, call)
                ? PriceOrigin.MANUAL : null);
    }

    private static boolean anyPrice(BigDecimal... prices) {
        for (BigDecimal price : prices) {
            if (price != null) {
                return true;
            }
        }
        return false;
    }
}
