package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.controlapi.database.entities.UsageReset;
import ru.agimate.controlapi.database.enums.ResetReason;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageResetRepository;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.WindowSum;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * The reset operation behind a purchase, support, an administrator and a plan upgrade. A purchase
 * writes {@code usage_resets} first: the row is the idempotency gate, so a repeated billing call
 * inserts nothing and never shifts the window a second time. A granted reset has no external event
 * and is journaled after the window actually moved.
 */
@Service
@RequiredArgsConstructor
public class UsageResetService {

    private final UsageResetRepository resetRepository;
    private final UsageWindowService windowService;
    private final PlanTotalsService totalsService;
    private final UsagePlanService planService;
    private final Clock clock;

    /** {@code applied} is false when the external reference was already recorded. */
    public record PurchaseResult(boolean applied, LocalDateTime resetsAt) {
    }

    /**
     * Sells a five-hour reset. It is granted only when the five-hour limit is exhausted and the
     * weekly one is not: otherwise the purchase would open nothing. A failed precondition throws,
     * which rolls the journal row back so a later retry can still succeed.
     */
    @Transactional
    public PurchaseResult purchase(UUID userId, String externalRef) {
        if (externalRef == null || externalRef.isBlank()) {
            throw new BadRequestStatusException("A purchase requires a billing external reference");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (resetRepository.insert(userId, UsageWindowKind.FIVE_HOURS, ResetReason.PURCHASE,
                externalRef, null, now) == 0) {
            UsageReset existing = resetRepository.findByExternalRef(externalRef)
                    .orElseThrow(() -> new ConflictStatusException(
                            "The external reference is already recorded"));
            if (!existing.getUserId().equals(userId)) {
                throw new ConflictStatusException(
                        "The external reference belongs to another user");
            }
            return new PurchaseResult(false,
                    windowService.states(userId, now).get(UsageWindowKind.FIVE_HOURS).resetsAt());
        }
        requireExhaustedFiveHoursAndFreeWeek(userId);
        boolean applied = windowService.reset(userId, UsageWindowKind.FIVE_HOURS, now);
        return new PurchaseResult(applied,
                applied ? now.plus(UsageWindowKind.FIVE_HOURS.duration()) : null);
    }

    /**
     * Issues a reset from inside the platform without a precondition: support, an administrator or a
     * plan upgrade. A purchase never comes through here — it needs its idempotency key and lives in
     * {@link #purchase}. The journal row is written only when a window was actually shifted: a user
     * with no anchor has no reset to record. Returns false in that case.
     */
    @Transactional
    public boolean grant(UUID userId, UsageWindowKind kind, ResetReason reason, UUID actorId) {
        if (reason != ResetReason.SUPPORT && reason != ResetReason.ADMIN
                && reason != ResetReason.UPGRADE) {
            throw new BadRequestStatusException(
                    "A reset is granted only as SUPPORT, ADMIN or UPGRADE");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        boolean applied = windowService.reset(userId, kind, now);
        if (applied) {
            resetRepository.insert(userId, kind, reason, null, actorId, now);
        }
        return applied;
    }

    private void requireExhaustedFiveHoursAndFreeWeek(UUID userId) {
        PlanLimits limits = planService.definition(userId).limits();
        Map<UsageWindowKind, WindowSum> windows = totalsService.totals(userId).windows();
        if (windows.get(UsageWindowKind.FIVE_HOURS).points()
                .compareTo(limits.fiveHours()) < 0) {
            throw new ConflictStatusException("The five-hour limit is not exhausted yet");
        }
        if (windows.get(UsageWindowKind.WEEK).points().compareTo(limits.week()) >= 0) {
            throw new ConflictStatusException(
                    "The weekly limit is exhausted: a five-hour reset opens nothing");
        }
    }
}
