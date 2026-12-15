package ru.agimate.controlapi.service.usage.plan;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.enums.PlanChangeCause;
import ru.agimate.controlapi.database.repositories.UserPlanChangeRepository;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanDefinition;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Grants a paid plan as a one-time 30-day gift. The gift is a normal assignment with
 * {@code source = GIFT} and an expiry; a repeated gift, including after expiry, is a conflict.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PlanGiftService {

    public static final int DURATION_DAYS = 30;

    private final UsagePlanService planService;
    private final UsagePlanAssignmentService assignmentService;
    private final UserPlanChangeRepository changeRepository;
    private final Clock clock;

    @Transactional
    public void grant(UUID userId, UUID planId) {
        UsagePlan plan = planService.plan(planId);
        if (plan.isSystem()) {
            throw new BadRequestStatusException("A system plan cannot be gifted");
        }
        if (!plan.isEnabled()) {
            throw new ConflictStatusException("The plan is disabled");
        }
        if (changeRepository.existsByUserIdAndCause(userId, PlanChangeCause.GIFT_GRANT)) {
            throw new ConflictStatusException("The gift was already granted");
        }
        PlanDefinition definition = planService.definition(userId);
        if (definition.assigned() && !definition.plan().isSystem()) {
            throw new ConflictStatusException("A plan is already assigned");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        try {
            assignmentService.assignGift(userId, planId, now, now.plusDays(DURATION_DAYS));
        } catch (DataIntegrityViolationException e) {
            // The partial unique index blocked a concurrent second gift; the transaction is
            // already rollback-only, so throwing rolls back and surfaces a 409.
            throw new ConflictStatusException("The gift was already granted");
        }
    }
}
