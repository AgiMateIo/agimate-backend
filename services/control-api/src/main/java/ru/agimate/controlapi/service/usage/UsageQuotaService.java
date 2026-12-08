package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageQuotaRepository;

import java.util.List;
import java.util.UUID;

/**
 * CRUD of the canonical quota — one row per platform provider and window. {@link UsageQuotaEnforcer}
 * does the checking, this class only keeps the rows. A duplicate is refused by
 * {@code uq_usage_quotas_key} and, for a friendlier error, by an existence check here.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageQuotaService {

    private final UsageQuotaRepository quotaRepository;

    /** The rows of one provider's wallet. */
    public List<UsageQuota> list(UUID providerId) {
        return quotaRepository.findAllByProviderId(providerId);
    }

    public UsageQuota quota(UUID quotaId) {
        return quotaRepository.findById(quotaId)
                .orElseThrow(() -> new NotFoundStatusException("Quota not found"));
    }

    @Transactional
    public UsageQuota create(UUID providerId, UsageWindowKind window, long limitAmount) {
        if (limitAmount < 1) {
            throw new BadRequestStatusException("Quota limit must be positive");
        }
        if (list(providerId).stream().anyMatch(q -> q.getWindow() == window)) {
            throw new ConflictStatusException("Quota for this provider and window already exists");
        }
        UsageQuota quota;
        try {
            // Flush now: a concurrent create hits uq_usage_quotas_key at commit, after the method
            // has returned, so the loser must get a conflict rather than a persistence error.
            quota = quotaRepository.saveAndFlush(UsageQuota.builder()
                    .providerId(providerId)
                    .window(window)
                    .limitAmount(limitAmount)
                    .build());
        } catch (DataIntegrityViolationException e) {
            throw new ConflictStatusException("Quota for this provider and window already exists");
        }
        log.info("Created usage quota id={} provider={} window={} limit={}",
                quota.getId(), providerId, window, limitAmount);
        return quota;
    }

    @Transactional
    public UsageQuota updateLimit(UUID quotaId, long limitAmount) {
        if (limitAmount < 1) {
            throw new BadRequestStatusException("Quota limit must be positive");
        }
        UsageQuota quota = quota(quotaId);
        quota.setLimitAmount(limitAmount);
        quota = quotaRepository.save(quota);
        log.info("Updated usage quota id={} limit={}", quotaId, limitAmount);
        return quota;
    }

    @Transactional
    public void delete(UUID quotaId) {
        quotaRepository.delete(quota(quotaId));
        log.info("Deleted usage quota id={}", quotaId);
    }
}
