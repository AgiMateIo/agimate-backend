package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.LlmQuota;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;
import ru.agimate.controlapi.database.repositories.LlmQuotaRepository;
import ru.agimate.controlapi.service.llm.QuotaExceededException;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Enforces the slide-window quotas of a scope against {@link UsageTotalsService}. The check runs
 * before every call, so an overrun is possible by at most one call. A scope with no quota rows is
 * unlimited — the totals are not read then, which keeps a BYOK provider with no limits free of
 * queries.
 *
 * <p>{@code noRollbackFor}: exceeding a quota is expected control flow, not a database failure. The
 * check joins the read-only transaction of the credentials path; without it the interceptor would
 * mark that transaction rollback-only and its commit would fail with
 * {@code UnexpectedRollbackException}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, noRollbackFor = QuotaExceededException.class)
public class UsageQuotaEnforcer {

    private final LlmQuotaRepository quotaRepository;
    private final UsageTotalsService totalsService;

    public void check(QuotaScope scope, UUID userId) {
        for (LlmQuota quota : quotas(scope)) {
            UsageTotalsService.UsageSum used = totalsService.totals(scope, userId, quota.getWindow());
            BigDecimal amount = quota.getMetric() == QuotaMetric.TOKENS
                    ? BigDecimal.valueOf(used.tokens()) : used.points();
            if (amount.compareTo(BigDecimal.valueOf(quota.getLimitAmount())) >= 0) {
                log.info("Usage quota exceeded scope={} window={} metric={} used={} limit={} user={}",
                        scope, quota.getWindow(), quota.getMetric(), amount, quota.getLimitAmount(),
                        userId);
                throw new QuotaExceededException(message(quota));
            }
        }
    }

    private List<LlmQuota> quotas(QuotaScope scope) {
        return switch (scope) {
            // Provider rows are the legacy USER/TOTAL wallet ceilings. AGENT rows are transitional:
            // per-agent limits are collapsed in a later task, and enforcing one user-wide meanwhile
            // would stop every other agent of that user. Resource rows have no subject and are
            // matched by their own scope.
            case QuotaScope.ProviderScope s -> quotaRepository.findAllByLlmProviderId(s.providerId())
                    .stream()
                    .filter(quota -> quota.getSubjectKind() != null
                            && quota.getSubjectKind() != UsageSubjectKind.AGENT)
                    .toList();
            case QuotaScope.LlmScope s -> quotaRepository.findAllByResourceAndModelPurpose(
                    UsageResource.LLM, s.purpose().name());
            case QuotaScope.ToolScope s -> quotaRepository.findAllByResourceAndConnectorCodeAndToolName(
                    UsageResource.TOOL, s.connectorCode(), s.toolName());
        };
    }

    /** Russian user-facing text: the run's ERROR message shows it verbatim. */
    private static String message(LlmQuota quota) {
        return windowName(quota.getWindow()) + " лимит " + metricName(quota.getMetric())
                + target(quota) + " исчерпан. Лимит освобождается по мере старения трат.";
    }

    private static String windowName(SlidingWindow window) {
        return switch (window) {
            case THREE_HOURS -> "Трёхчасовой";
            case DAY -> "Дневной";
            case WEEK -> "Недельный";
            case MONTH -> "Месячный";
        };
    }

    private static String metricName(QuotaMetric metric) {
        return metric == QuotaMetric.TOKENS ? "токенов" : "трат";
    }

    private static String target(LlmQuota quota) {
        if (quota.getResource() == UsageResource.LLM) {
            return " на модели для " + purposeName(quota.getModelPurpose());
        }
        if (quota.getResource() == UsageResource.TOOL) {
            return " на инструмент «" + quota.getConnectorCode() + "." + quota.getToolName() + "»";
        }
        return quota.getSubjectKind() == UsageSubjectKind.TOTAL
                ? " на провайдера" : " на пользователя";
    }

    private static String purposeName(String purpose) {
        return purpose == null ? "всех назначений" : switch (LlmPurpose.valueOf(purpose)) {
            case CHAT -> "чата";
            case IMAGE -> "изображений";
            case VISION -> "распознавания изображений";
            case AUDIO_IN -> "распознавания речи";
            case AUDIO_OUT -> "синтеза речи";
            case ROUTINE -> "служебных задач";
        };
    }
}
