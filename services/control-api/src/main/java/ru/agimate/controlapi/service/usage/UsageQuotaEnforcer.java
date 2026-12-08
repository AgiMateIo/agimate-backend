package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.service.llm.QuotaExceededException;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Enforces the slide-window quotas of a provider wallet against {@link UsageTotalsService}. The
 * check runs before every call, so an overrun is possible by at most one call. A provider with no
 * quota rows is unlimited — the totals are not read then.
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

    public void check(UUID providerId, UUID userId) {
        for (UsageQuota quota : usageQuotaService.list(providerId)) {
            UsageTotalsService.UsageSum used =
                    totalsService.totals(providerId, userId, quota.getWindow());
            BigDecimal amount = used.points();
            if (amount.compareTo(BigDecimal.valueOf(quota.getLimitAmount())) >= 0) {
                log.info("Usage quota exceeded provider={} window={} used={} limit={} user={}",
                        providerId, quota.getWindow(), amount, quota.getLimitAmount(), userId);
                throw new QuotaExceededException(message(quota), quota.getWindow());
            }
        }
    }

    /** Russian user-facing text: the run's ERROR message shows it verbatim. */
    private static String message(UsageQuota quota) {
        return QuotaTexts.windowName(quota.getWindow())
                + " лимит трат на провайдера исчерпан. Лимит освобождается по мере старения трат.";
    }
}
