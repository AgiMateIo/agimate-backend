package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.LlmQuota;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;
import ru.agimate.controlapi.database.repositories.LlmQuotaRepository;
import ru.agimate.controlapi.service.usage.QuotaScope.LlmScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ProviderScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ToolScope;

import java.util.List;
import java.util.UUID;

/**
 * CRUD of the canonical quota — one row per {@link QuotaScope}, window and metric. The scope is a
 * provider's wallet or a resource (a model purpose or a connector tool); {@link UsageQuotaEnforcer}
 * does the checking, this class only keeps the rows. Until the shape-specific unique constraint
 * lands, a duplicate is refused by an existence check on the same scope, window and metric.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageQuotaService {

    private final LlmQuotaRepository quotaRepository;

    /** The rows of one scope; the old AGENT rows are not part of the canonical provider scope. */
    public List<LlmQuota> list(QuotaScope scope) {
        return switch (scope) {
            case ProviderScope s -> quotaRepository.findAllByLlmProviderId(s.providerId()).stream()
                    .filter(UsageQuotaService::isCanonicalProviderRow)
                    .toList();
            case LlmScope s -> quotaRepository.findAllByResourceAndModelPurpose(
                    UsageResource.LLM, s.purpose().name());
            case ToolScope s -> quotaRepository.findAllByResourceAndConnectorCodeAndToolName(
                    UsageResource.TOOL, s.connectorCode(), s.toolName());
        };
    }

    /** Every resource quota — the admin's view when neither provider nor resource is asked for. */
    public List<LlmQuota> listResourceQuotas() {
        return quotaRepository.findAllByResourceIsNotNull();
    }

    public LlmQuota quota(UUID quotaId) {
        return quotaRepository.findById(quotaId)
                .orElseThrow(() -> new NotFoundStatusException("Quota not found"));
    }

    @Transactional
    public LlmQuota create(QuotaScope scope, SlidingWindow window, QuotaMetric metric, long limitAmount) {
        if (limitAmount < 1) {
            throw new BadRequestStatusException("Quota limit must be positive");
        }
        if (list(scope).stream().anyMatch(q -> q.getWindow() == window && q.getMetric() == metric)) {
            throw new ConflictStatusException("Quota for this scope, window and metric already exists");
        }
        LlmQuota.LlmQuotaBuilder builder = LlmQuota.builder()
                .window(window)
                .metric(metric)
                .limitAmount(limitAmount);
        switch (scope) {
            case ProviderScope s -> builder
                    .llmProviderId(s.providerId())
                    // The canonical provider scope is one wallet ceiling; the old USER/TOTAL split
                    // collapses into it in the data migration.
                    .subjectKind(UsageSubjectKind.TOTAL);
            case LlmScope s -> builder
                    .resource(UsageResource.LLM)
                    .modelPurpose(s.purpose().name());
            case ToolScope s -> builder
                    .resource(UsageResource.TOOL)
                    .connectorCode(s.connectorCode())
                    .toolName(s.toolName());
        }
        LlmQuota quota = quotaRepository.save(builder.build());
        log.info("Created usage quota id={} scope={} window={} metric={} limit={}",
                quota.getId(), scope, window, metric, limitAmount);
        return quota;
    }

    @Transactional
    public LlmQuota updateLimit(UUID quotaId, long limitAmount) {
        if (limitAmount < 1) {
            throw new BadRequestStatusException("Quota limit must be positive");
        }
        LlmQuota quota = quota(quotaId);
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

    /** The scope a stored row belongs to — the authorization step of update and delete. */
    public QuotaScope scopeOf(LlmQuota quota) {
        if (quota.getLlmProviderId() != null) {
            return new ProviderScope(quota.getLlmProviderId());
        }
        if (quota.getResource() == UsageResource.LLM) {
            return new LlmScope(LlmPurpose.valueOf(quota.getModelPurpose()));
        }
        if (quota.getResource() == UsageResource.TOOL) {
            return new ToolScope(quota.getConnectorCode(), quota.getToolName());
        }
        throw new IllegalStateException("Quota " + quota.getId() + " belongs to no scope");
    }

    /**
     * The scope a request asks for. A provider is one dimension, a resource the other: exactly one
     * must be present, and a resource quota must name all of its own fields and none of the other
     * resource's.
     */
    public QuotaScope scopeOf(UUID providerId, UsageResource resource, LlmPurpose modelPurpose,
                              String connectorCode, String toolName) {
        String connector = blankToNull(connectorCode);
        String tool = blankToNull(toolName);
        if (providerId != null) {
            if (resource != null || modelPurpose != null || connector != null || tool != null) {
                throw new BadRequestStatusException("A provider quota takes only providerId");
            }
            return new ProviderScope(providerId);
        }
        if (resource == null) {
            throw new BadRequestStatusException("Either providerId or resource is required");
        }
        return switch (resource) {
            case LLM -> {
                if (modelPurpose == null) {
                    throw new BadRequestStatusException(
                            "A model-purpose quota requires modelPurpose");
                }
                if (connector != null || tool != null) {
                    throw new BadRequestStatusException(
                            "A model-purpose quota takes no connectorCode or toolName");
                }
                yield new LlmScope(modelPurpose);
            }
            case TOOL -> {
                if (connector == null || tool == null) {
                    throw new BadRequestStatusException(
                            "A tool quota requires connectorCode and toolName");
                }
                if (modelPurpose != null) {
                    throw new BadRequestStatusException("A tool quota takes no modelPurpose");
                }
                yield new ToolScope(connector, tool);
            }
        };
    }

    private static boolean isCanonicalProviderRow(LlmQuota quota) {
        return quota.getSubjectKind() != null && quota.getSubjectKind() != UsageSubjectKind.AGENT;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
