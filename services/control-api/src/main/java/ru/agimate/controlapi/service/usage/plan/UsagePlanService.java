package ru.agimate.controlapi.service.usage.plan;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.entities.UserPlanChange;
import ru.agimate.controlapi.database.entities.UserUsagePlan;
import ru.agimate.controlapi.database.enums.PlanChangeCause;
import ru.agimate.controlapi.database.enums.PlanSource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.projections.PlanAssignmentCountProjection;
import ru.agimate.controlapi.database.repositories.UsagePlanLimitRepository;
import ru.agimate.controlapi.database.repositories.UsagePlanRepository;
import ru.agimate.controlapi.database.repositories.UserPlanChangeRepository;
import ru.agimate.controlapi.database.repositories.UserUsagePlanRepository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * CRUD of the tariff plans and the user assignments. A plan is edited as a whole set — both window
 * limits and the caps of its slices — so the admin never carries limit ids. A user without an
 * assignment is on the system {@code free} plan, and a missing plan or limit is a broken invariant,
 * not an unlimited plan.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsagePlanService {

    private static final String FREE_CODE = "free";
    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]{1,31}$");

    private final UsagePlanRepository planRepository;
    private final UsagePlanLimitRepository limitRepository;
    private final UserUsagePlanRepository userPlanRepository;
    private final UserPlanChangeRepository changeRepository;
    private final Clock clock;

    /** The two independent window limits of a plan; neither is derived from the other. */
    public record PlanLimits(BigDecimal fiveHours, BigDecimal week) {

        public BigDecimal of(UsageWindowKind window) {
            return switch (window) {
                case FIVE_HOURS -> fiveHours;
                case WEEK -> week;
            };
        }
    }

    /** One desired cap row: a slice is matched by its shape, and its window is its own. */
    public record PlanCapSpec(UsageWindowKind window, BigDecimal limitPoints, UsageResource resource,
                              String modelPurpose, String connectorCode, String toolName) {
    }

    public record PlanCreate(String code, String name, PlanLimits limits, List<PlanCapSpec> caps,
                             Integer inactivityDays) {
    }

    public record PlanUpdate(String name, PlanLimits limits, List<PlanCapSpec> caps,
                             Integer inactivityDays, Boolean enabled) {
    }

    public record PlanDefinition(UsagePlan plan, boolean assigned, PlanLimits limits,
                                 List<UsagePlanLimit> caps) {
    }

    public record PlanView(UsagePlan plan, PlanLimits limits, List<UsagePlanLimit> caps,
                           long assignments) {
    }

    /** The plan a user is on: the explicit assignment, otherwise the system {@code free}. */
    public PlanDefinition definition(UUID userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        Optional<UserUsagePlan> assignment = userPlanRepository.findByUserId(userId)
                .filter(row -> row.getExpiresAt() == null || row.getExpiresAt().isAfter(now));
        UsagePlan plan = assignment
                .map(row -> planRepository.findById(row.getPlanId())
                        .orElseThrow(() -> new IllegalStateException("The assigned plan is missing")))
                .orElseGet(this::freePlan);
        List<UsagePlanLimit> rows = limitRepository.findAllByPlanId(plan.getId());
        return new PlanDefinition(plan, assignment.isPresent(), limitsOf(rows), capsOf(rows));
    }

    /** The system plan every unassigned user is on. A missing row is a broken invariant. */
    public UsagePlan freePlan() {
        return planRepository.findByCode(FREE_CODE)
                .orElseThrow(() -> new IllegalStateException("The free plan is missing"));
    }

    public UsagePlan plan(UUID planId) {
        return planRepository.findById(planId)
                .orElseThrow(() -> new NotFoundStatusException("Plan not found"));
    }

    public List<PlanView> list() {
        List<UsagePlan> plans = planRepository.findAll(Sort.by("code"));
        return views(plans, true);
    }

    /**
     * All plans with limits and caps but without assignment counts — the public pricing page does not
     * show them, and a count per plan would be an extra query per plan for nothing.
     */
    public List<PlanView> listWithoutAssignments() {
        return views(planRepository.findAll(Sort.by("code")), false);
    }

    private List<PlanView> views(List<UsagePlan> plans, boolean withAssignments) {
        if (plans.isEmpty()) {
            return List.of();
        }
        List<UUID> planIds = plans.stream().map(UsagePlan::getId).toList();
        Map<UUID, List<UsagePlanLimit>> rowsByPlan = limitRepository.findAllByPlanIdIn(planIds)
                .stream()
                .collect(Collectors.groupingBy(UsagePlanLimit::getPlanId));
        Map<UUID, Long> assignmentsByPlan = withAssignments
                ? userPlanRepository.countByPlanIdIn(planIds).stream()
                        .collect(Collectors.toMap(PlanAssignmentCountProjection::getPlanId,
                                PlanAssignmentCountProjection::getPlanCount))
                : Map.of();
        return plans.stream()
                .map(plan -> {
                    List<UsagePlanLimit> rows = rowsByPlan.getOrDefault(plan.getId(), List.of());
                    return new PlanView(plan, limitsOf(rows), capsOf(rows),
                            assignmentsByPlan.getOrDefault(plan.getId(), 0L));
                })
                .toList();
    }

    public PlanView view(UUID planId) {
        UsagePlan plan = plan(planId);
        List<UsagePlanLimit> rows = limitRepository.findAllByPlanId(planId);
        return new PlanView(plan, limitsOf(rows), capsOf(rows),
                userPlanRepository.countByPlanId(planId));
    }

    @Transactional
    public PlanView create(PlanCreate spec) {
        validate(spec.limits(), spec.caps(), spec.inactivityDays());
        if (planRepository.existsByCode(spec.code())) {
            throw new ConflictStatusException("A plan with this code already exists");
        }
        if (spec.code() == null || !CODE_PATTERN.matcher(spec.code()).matches()) {
            throw new BadRequestStatusException("A plan code must match ^[a-z0-9][a-z0-9_-]{1,31}$");
        }
        UsagePlan plan = planRepository.save(UsagePlan.builder()
                .code(spec.code())
                .name(spec.name())
                .inactivityDays(spec.inactivityDays())
                .build());
        List<UsagePlanLimit> caps = capRows(plan.getId(), spec.caps());
        List<UsagePlanLimit> rows = new ArrayList<>(limitsRows(plan.getId(), spec.limits()));
        rows.addAll(caps);
        limitRepository.saveAll(rows);
        return new PlanView(plan, spec.limits(), caps, 0);
    }

    @Transactional
    public PlanView update(UUID planId, PlanUpdate spec) {
        UsagePlan plan = plan(planId);
        if (plan.isSystem() && Boolean.FALSE.equals(spec.enabled())) {
            throw new BadRequestStatusException("The system plan cannot be disabled");
        }
        validate(spec.limits(), spec.caps(), spec.inactivityDays());
        // The bulk delete runs now; a derived one would flush after the replacement inserts and
        // collide with uq_usage_plan_limits_key.
        limitRepository.deleteAllByPlanId(planId);
        List<UsagePlanLimit> caps = capRows(planId, spec.caps());
        List<UsagePlanLimit> rows = new ArrayList<>(limitsRows(planId, spec.limits()));
        rows.addAll(caps);
        limitRepository.saveAll(rows);
        plan.setName(spec.name());
        plan.setInactivityDays(spec.inactivityDays());
        if (spec.enabled() != null) {
            plan.setEnabled(spec.enabled());
        }
        planRepository.save(plan);
        return new PlanView(plan, spec.limits(), caps, userPlanRepository.countByPlanId(planId));
    }

    @Transactional
    public void delete(UUID planId) {
        UsagePlan plan = plan(planId);
        if (plan.isSystem()) {
            throw new BadRequestStatusException("A system plan cannot be deleted");
        }
        if (userPlanRepository.countByPlanId(planId) > 0) {
            throw new ConflictStatusException("The plan is assigned to users");
        }
        if (changeRepository.existsByPlanId(planId)) {
            throw new ConflictStatusException("The plan is referenced by plan change history");
        }
        planRepository.delete(plan);
    }

    @Transactional
    public void assign(UUID userId, UUID planId, UUID assignedBy) {
        applyChange(userId, planId, PlanSource.ADMIN, assignedBy, LocalDateTime.now(clock), null,
                PlanChangeCause.ADMIN_ASSIGN, false);
    }

    @Transactional
    public void assignGift(UUID userId, UUID planId, LocalDateTime assignedAt,
                           LocalDateTime expiresAt) {
        applyChange(userId, planId, PlanSource.GIFT, null, assignedAt, expiresAt,
                PlanChangeCause.GIFT_GRANT, true);
    }

    private void applyChange(UUID userId, UUID planId, PlanSource source, UUID actorId,
                             LocalDateTime assignedAt, LocalDateTime expiresAt,
                             PlanChangeCause cause, boolean flushHistory) {
        plan(planId);
        UserUsagePlan existing = userPlanRepository.findByUserId(userId).orElse(null);
        UUID fromPlanId = activePlanId(existing, assignedAt);
        UserUsagePlan assignment = existing != null
                ? existing
                : UserUsagePlan.builder().userId(userId).build();
        assignment.setPlanId(planId);
        assignment.setAssignedBy(actorId);
        assignment.setAssignedAt(assignedAt);
        assignment.setExpiresAt(expiresAt);
        assignment.setSource(source);
        userPlanRepository.save(assignment);
        if (!fromPlanId.equals(planId)) {
            UserPlanChange change = UserPlanChange.builder()
                    .userId(userId)
                    .fromPlanId(fromPlanId)
                    .toPlanId(planId)
                    .cause(cause)
                    .actorId(actorId)
                    .expiresAt(expiresAt)
                    .changedAt(assignedAt)
                    .build();
            if (flushHistory) {
                changeRepository.saveAndFlush(change);
            } else {
                changeRepository.save(change);
            }
        }
    }

    private UUID activePlanId(UserUsagePlan row, LocalDateTime now) {
        if (row != null && (row.getExpiresAt() == null || row.getExpiresAt().isAfter(now))) {
            return row.getPlanId();
        }
        return freePlan().getId();
    }

    @Transactional
    public void unassign(UUID userId, UUID actorId) {
        userPlanRepository.findByUserId(userId).ifPresent(row -> {
            LocalDateTime now = LocalDateTime.now(clock);
            if (row.getExpiresAt() == null || row.getExpiresAt().isAfter(now)) {
                UsagePlan free = freePlan();
                if (!row.getPlanId().equals(free.getId())) {
                    changeRepository.save(UserPlanChange.builder()
                            .userId(userId)
                            .fromPlanId(row.getPlanId())
                            .toPlanId(free.getId())
                            .cause(PlanChangeCause.ADMIN_UNASSIGN)
                            .actorId(actorId)
                            .changedAt(now)
                            .build());
                }
            }
            userPlanRepository.delete(row);
        });
    }

    private void validate(PlanLimits limits, List<PlanCapSpec> caps, Integer inactivityDays) {
        if (inactivityDays != null && inactivityDays <= 0) {
            throw new BadRequestStatusException("Inactivity days must be positive");
        }
        if (limits == null || limits.fiveHours() == null || limits.week() == null) {
            throw new BadRequestStatusException("Both window limits are required");
        }
        if (limits.fiveHours().signum() <= 0 || limits.week().signum() <= 0) {
            throw new BadRequestStatusException("Plan limits must be positive");
        }
        Set<CapKey> seen = new HashSet<>();
        for (PlanCapSpec cap : caps == null ? List.<PlanCapSpec>of() : caps) {
            validateCapShape(cap);
            if (cap.limitPoints() == null || cap.limitPoints().signum() <= 0) {
                throw new BadRequestStatusException("Cap limits must be positive");
            }
            if (!seen.add(new CapKey(cap.window(), cap.resource(), cap.modelPurpose(),
                    cap.connectorCode(), cap.toolName()))) {
                throw new BadRequestStatusException("Duplicate cap for the same slice and window");
            }
            if (cap.limitPoints().compareTo(limits.of(cap.window())) > 0) {
                throw new BadRequestStatusException("Cap exceeds the limit of its window");
            }
        }
    }

    /** The shape of {@code chk_usage_plan_limits_shape}, checked here so a bad body is a 400. */
    private static void validateCapShape(PlanCapSpec cap) {
        if (cap == null) {
            throw new BadRequestStatusException("A cap entry is required");
        }
        if (cap.window() == null) {
            throw new BadRequestStatusException("A cap window is required");
        }
        if (cap.resource() == null) {
            throw new BadRequestStatusException("A cap resource is required");
        }
        if (isBlank(cap.modelPurpose()) || isBlank(cap.connectorCode()) || isBlank(cap.toolName())) {
            throw new BadRequestStatusException("Cap names must not be blank");
        }
        if (cap.resource() == UsageResource.LLM
                && (cap.connectorCode() != null || cap.toolName() != null)) {
            throw new BadRequestStatusException("An LLM cap cannot name a connector or a tool");
        }
        if (cap.resource() == UsageResource.TOOL) {
            if (cap.modelPurpose() != null) {
                throw new BadRequestStatusException("A tool cap cannot name a model purpose");
            }
            if ((cap.connectorCode() == null) != (cap.toolName() == null)) {
                throw new BadRequestStatusException(
                        "A tool cap must name both a connector and a tool, or neither");
            }
        }
    }

    private static boolean isBlank(String value) {
        return value != null && value.isBlank();
    }

    private static PlanLimits limitsOf(List<UsagePlanLimit> rows) {
        List<UsagePlanLimit> general = rows.stream()
                .filter(row -> row.getResource() == null)
                .toList();
        return new PlanLimits(limitPoints(general, UsageWindowKind.FIVE_HOURS),
                limitPoints(general, UsageWindowKind.WEEK));
    }

    private static BigDecimal limitPoints(List<UsagePlanLimit> rows, UsageWindowKind window) {
        return rows.stream()
                .filter(row -> row.getWindow() == window)
                .map(UsagePlanLimit::getLimitPoints)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "The plan has no " + window + " window limit"));
    }

    private static List<UsagePlanLimit> capsOf(List<UsagePlanLimit> rows) {
        return rows.stream().filter(row -> row.getResource() != null).toList();
    }

    private static List<UsagePlanLimit> limitsRows(UUID planId, PlanLimits limits) {
        return List.of(
                UsagePlanLimit.builder().planId(planId)
                        .window(UsageWindowKind.FIVE_HOURS).limitPoints(limits.fiveHours()).build(),
                UsagePlanLimit.builder().planId(planId)
                        .window(UsageWindowKind.WEEK).limitPoints(limits.week()).build());
    }

    private static List<UsagePlanLimit> capRows(UUID planId, List<PlanCapSpec> caps) {
        return caps.stream()
                .map(cap -> UsagePlanLimit.builder()
                        .planId(planId)
                        .window(cap.window())
                        .limitPoints(cap.limitPoints())
                        .resource(cap.resource())
                        .modelPurpose(cap.modelPurpose())
                        .connectorCode(cap.connectorCode())
                        .toolName(cap.toolName())
                        .build())
                .toList();
    }

    private record CapKey(UsageWindowKind window, UsageResource resource, String modelPurpose,
                          String connectorCode, String toolName) {
    }
}
