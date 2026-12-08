package ru.agimate.controlapi.service.usage.plan;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.PlanRefResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageGroupResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanOverviewResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePurposeResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageToolResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageWindowResponse;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.usage.UsageWindowService;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.PlanUsage;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.Row;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanDefinition;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The read-only plan overview: both windows with their limit, spend, remaining points, the share of
 * the limit, and the breakdown by model purpose, by tool and by resource-group caps. The cap rule
 * is not repeated here — {@link PlanCaps} is the single source of which rows a cap covers.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsagePlanViewService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final UsagePlanService usagePlanService;
    private final PlanTotalsService planTotalsService;
    private final UsageWindowService windowService;
    private final Clock clock;

    public UsagePlanOverviewResponse overview(UUID userId) {
        PlanDefinition definition = usagePlanService.definition(userId);
        PlanUsage totals = planTotalsService.totals(userId);
        LocalDateTime now = LocalDateTime.now(clock);
        Map<UsageWindowKind, WindowState> states = windowService.states(userId, now);
        PlanRefResponse plan = new PlanRefResponse(definition.plan().getCode(),
                definition.plan().getName(), definition.assigned() ? "ASSIGNED" : "FREE");
        // Iterate the enum, not the totals map: the map's order is unspecified and the API's order
        // is FIVE_HOURS, WEEK.
        List<UsageWindowResponse> windows = Arrays.stream(UsageWindowKind.values())
                .map(window -> windowResponse(window, definition, totals, states.get(window)))
                .toList();
        return new UsagePlanOverviewResponse(plan, windows);
    }

    private static UsageWindowResponse windowResponse(UsageWindowKind window, PlanDefinition definition,
                                                      PlanUsage totals, WindowState state) {
        BigDecimal limit = definition.limits().of(window);
        BigDecimal used = totals.windows().get(window).points();
        List<UsageGroupResponse> groups = definition.caps().stream()
                .filter(cap -> cap.getWindow() == window && PlanCaps.isGroup(cap))
                .map(cap -> groupResponse(cap, window, totals, limit))
                .toList();
        List<Row> rows = totals.rows().stream()
                .filter(row -> row.points(window).signum() != 0)
                .toList();
        List<UsagePurposeResponse> purposes = rows.stream()
                .filter(row -> row.key().resource() == UsageResource.LLM)
                .map(row -> purposeResponse(row, window, definition.caps(), limit, used))
                .toList();
        List<UsageToolResponse> tools = rows.stream()
                .filter(row -> row.key().resource() == UsageResource.TOOL)
                .map(row -> toolResponse(row, window, definition.caps(), limit, used))
                .toList();
        LocalDateTime windowStart = state.active() ? state.openedAt() : null;
        LocalDateTime resetAt = state.active() ? state.resetsAt() : null;
        return new UsageWindowResponse(window, windowStart, resetAt, limit, used,
                limit.subtract(used), percent(used, limit), groups, purposes, tools);
    }

    private static UsageGroupResponse groupResponse(UsagePlanLimit cap, UsageWindowKind window,
                                                    PlanUsage totals, BigDecimal limit) {
        BigDecimal points = totals.points(window, key -> PlanCaps.covers(cap, key));
        return new UsageGroupResponse(cap.getResource(), points, cap.getLimitPoints(),
                percent(points, limit), percent(points, cap.getLimitPoints()));
    }

    private static UsagePurposeResponse purposeResponse(Row row, UsageWindowKind window,
                                                        List<UsagePlanLimit> caps, BigDecimal limit,
                                                        BigDecimal used) {
        BigDecimal points = row.points(window);
        UsagePlanLimit cap = ownCap(caps, window, row.key());
        BigDecimal capPoints = cap == null ? null : cap.getLimitPoints();
        return new UsagePurposeResponse(LlmPurpose.byNameOrNull(row.key().modelPurpose()), points,
                percent(points, limit), percent(points, used), row.calls(window),
                capPoints, cap == null ? null : percent(points, capPoints));
    }

    private static UsageToolResponse toolResponse(Row row, UsageWindowKind window,
                                                  List<UsagePlanLimit> caps, BigDecimal limit,
                                                  BigDecimal used) {
        BigDecimal points = row.points(window);
        UsagePlanLimit cap = ownCap(caps, window, row.key());
        BigDecimal capPoints = cap == null ? null : cap.getLimitPoints();
        return new UsageToolResponse(row.key().connectorCode(), row.key().toolName(), points,
                percent(points, limit), percent(points, used), row.calls(window),
                capPoints, cap == null ? null : percent(points, capPoints));
    }

    /** The row's own cap: a non-group cap of its window that covers its slice, or {@code null}. */
    private static UsagePlanLimit ownCap(List<UsagePlanLimit> caps, UsageWindowKind window,
                                         SliceKey key) {
        return caps.stream()
                .filter(cap -> cap.getWindow() == window && !PlanCaps.isGroup(cap)
                        && PlanCaps.covers(cap, key))
                .findFirst()
                .orElse(null);
    }

    private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        if (whole.signum() == 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        return HUNDRED.multiply(part).divide(whole, 2, RoundingMode.HALF_UP);
    }
}
