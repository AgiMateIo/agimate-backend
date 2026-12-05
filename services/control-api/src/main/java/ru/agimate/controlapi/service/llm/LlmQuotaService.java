package ru.agimate.controlapi.service.llm;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.LlmQuota;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;
import ru.agimate.controlapi.database.repositories.LlmQuotaRepository;

import java.util.List;
import java.util.UUID;

/**
 * The provider-scoped quota CRUD. Enforcement of a sliding window lives in
 * {@link ru.agimate.controlapi.service.usage.UsageQuotaEnforcer}; this class keeps the BYOK manage
 * API until the canonical quota API replaces it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LlmQuotaService {

    private final LlmQuotaRepository quotaRepository;

    // ---- BYOK quotas: the manage CRUD (ownership of the provider is checked by the calling controller layer
    // through LlmProviderService.requireOwned) ------------------------------------------------

    public List<LlmQuota> listForProvider(UUID providerId) {
        return quotaRepository.findAllByLlmProviderId(providerId);
    }

    @Transactional
    public LlmQuota create(UUID providerId, UsageSubjectKind subjectKind,
                           SlidingWindow window, long limitAmount) {
        // The manage API keeps its DAY/MONTH surface until the canonical quota API widens it
        // together with the resource quotas.
        if (window != SlidingWindow.DAY && window != SlidingWindow.MONTH) {
            throw new BadRequestStatusException(
                    "Quota window " + window + " is not supported yet; use DAY or MONTH");
        }
        if (quotaRepository.existsByLlmProviderIdAndSubjectKindAndWindow(providerId, subjectKind, window)) {
            throw new ConflictStatusException("Quota for this subject and window already exists");
        }
        LlmQuota quota = quotaRepository.save(LlmQuota.builder()
                .llmProviderId(providerId)
                .subjectKind(subjectKind)
                .window(window)
                .limitAmount(limitAmount)
                .build());
        log.info("Created LLM quota provider={} kind={} window={} limit={}",
                providerId, subjectKind, window, limitAmount);
        return quota;
    }

    @Transactional
    public LlmQuota updateLimit(UUID providerId, UUID quotaId, long limitAmount) {
        LlmQuota quota = quotaRepository.findByIdAndLlmProviderId(quotaId, providerId)
                .orElseThrow(() -> new NotFoundStatusException("Quota not found"));
        quota.setLimitAmount(limitAmount);
        quota = quotaRepository.save(quota);
        log.info("Updated LLM quota id={} provider={} limit={}", quotaId, providerId, limitAmount);
        return quota;
    }

    @Transactional
    public void delete(UUID providerId, UUID quotaId) {
        LlmQuota quota = quotaRepository.findByIdAndLlmProviderId(quotaId, providerId)
                .orElseThrow(() -> new NotFoundStatusException("Quota not found"));
        quotaRepository.delete(quota);
        log.info("Deleted LLM quota id={} provider={}", quotaId, providerId);
    }
}
