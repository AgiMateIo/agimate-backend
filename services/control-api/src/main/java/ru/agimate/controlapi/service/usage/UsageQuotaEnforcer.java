package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.llm.QuotaExceededException;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Enforces the slide-window quotas of a scope against {@link UsageTotalsService}. The check runs
 * before every call, so an overrun is possible by at most one call. A scope with no quota rows is
 * unlimited — the totals are not read then.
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

    private final UsageQuotaService usageQuotaService;
    private final UsageTotalsService totalsService;

    public void check(QuotaScope scope, UUID userId) {
        for (UsageQuota quota : usageQuotaService.list(scope)) {
            UsageTotalsService.UsageSum used = totalsService.totals(scope, userId, quota.getWindow());
            BigDecimal amount = used.points();
            if (amount.compareTo(BigDecimal.valueOf(quota.getLimitAmount())) >= 0) {
                log.info("Usage quota exceeded scope={} window={} used={} limit={} user={}",
                        scope, quota.getWindow(), amount, quota.getLimitAmount(), userId);
                throw new QuotaExceededException(message(quota));
            }
        }
    }

    /** Russian user-facing text: the run's ERROR message shows it verbatim. */
    private static String message(UsageQuota quota) {
        return QuotaTexts.windowName(quota.getWindow()) + " лимит трат" + target(quota)
                + " исчерпан. Лимит освобождается по мере старения трат.";
    }

    private static String target(UsageQuota quota) {
        if (quota.getResource() == UsageResource.LLM) {
            return " на модели для " + QuotaTexts.purposeName(quota.getModelPurpose());
        }
        if (quota.getResource() == UsageResource.TOOL) {
            return " на инструмент «"
                    + QuotaTexts.toolName(quota.getConnectorCode(), quota.getToolName()) + "»";
        }
        return " на провайдера";
    }
}
