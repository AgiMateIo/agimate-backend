package ru.agimate.controlapi.service.usage.plan;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.enums.ResetReason;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.usage.UsageResetService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Assigns a plan and resets the windows when the new limits are higher. Without the reset a user
 * who just paid for a bigger weekly budget would stay blocked until the old week expires. A
 * downgrade resets nothing: the lower limit is enough for the next check to see the overspend.
 */
@Service
@RequiredArgsConstructor
public class UsagePlanAssignmentService {

    private final UsagePlanService planService;
    private final UsageResetService resetService;

    @Transactional
    public void assign(UUID userId, UUID planId, UUID actorId) {
        PlanLimits before = planService.definition(userId).limits();
        planService.assign(userId, planId, actorId);
        PlanLimits after = planService.definition(userId).limits();
        if (isUpgrade(before, after)) {
            resetService.grant(userId, UsageWindowKind.FIVE_HOURS, ResetReason.UPGRADE, actorId);
            resetService.grant(userId, UsageWindowKind.WEEK, ResetReason.UPGRADE, actorId);
        }
    }

    @Transactional
    public void assignGift(UUID userId, UUID planId, LocalDateTime assignedAt,
                           LocalDateTime expiresAt) {
        PlanLimits before = planService.definition(userId).limits();
        planService.assignGift(userId, planId, assignedAt, expiresAt);
        PlanLimits after = planService.definition(userId).limits();
        if (isUpgrade(before, after)) {
            resetService.grant(userId, UsageWindowKind.FIVE_HOURS, ResetReason.UPGRADE, null);
            resetService.grant(userId, UsageWindowKind.WEEK, ResetReason.UPGRADE, null);
        }
    }

    private static boolean isUpgrade(PlanLimits before, PlanLimits after) {
        int week = after.week().compareTo(before.week());
        return week > 0 || (week == 0 && after.fiveHours().compareTo(before.fiveHours()) > 0);
    }
}
