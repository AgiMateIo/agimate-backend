package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Enforces the anchored-window quotas of a provider wallet against {@link UsageTotalsService}. The
 * check runs before every call, so an overrun is possible by at most one call. A provider with no
 * quota rows is unlimited — the totals and the window state are not read then.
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
    private final UsageWindowService windowService;
    private final Clock clock;

    public void check(UUID providerId, UUID userId) {
        for (UsageQuota quota : usageQuotaService.list(providerId)) {
            UsageTotalsService.UsageSum used =
                    totalsService.totals(providerId, userId, quota.getWindow());
            BigDecimal amount = used.points();
            if (amount.compareTo(BigDecimal.valueOf(quota.getLimitAmount())) >= 0) {
                LocalDateTime now = LocalDateTime.now(clock);
                WindowState state = windowService.states(userId, now).get(quota.getWindow());
                // The window may have expired between the totals read and this one; an inactive
                // window has zero spend and must not refuse, and it has no reset moment to name.
                if (!state.active()) {
                    continue;
                }
                log.info("Usage quota exceeded provider={} window={} used={} limit={} user={}",
                        providerId, quota.getWindow(), amount, quota.getLimitAmount(), userId);
                throw new QuotaExceededException(
                        message(quota, state.resetsAt(), now), quota.getWindow());
            }
        }
    }

    /** Russian user-facing text: the run's ERROR message shows it verbatim. */
    private static String message(UsageQuota quota, LocalDateTime resetsAt, LocalDateTime now) {
        return QuotaTexts.windowName(quota.getWindow())
                + " лимит трат на провайдера исчерпан. " + QuotaTexts.resetMoment(resetsAt, now);
    }
}
