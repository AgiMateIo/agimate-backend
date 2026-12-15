package ru.agimate.controlapi.service.usage.plan;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.dto.MessageError;
import ru.agimate.controlapi.service.dto.MessageErrorCodes;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.usage.QuotaTexts;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Enforces the plan-wide limits and the caps of the calling slice against
 * {@link PlanTotalsService}. The plan-wide limit is checked first: when it is exhausted, blaming a
 * slice would mislead — the slice is not at fault. The caps go narrow level first, then the
 * resource group, so a tool cap never spills over to another tool. Within a level the refusal names
 * the farther exhausted window: the five-hour one frees up first, so refusing again right after
 * waiting it out would be pointless.
 *
 * <p>{@code noRollbackFor}: exceeding a plan is expected control flow, not a database failure. The
 * check joins the read-only transaction of the credentials path; without it the interceptor would
 * mark that transaction rollback-only and its commit would fail with
 * {@code UnexpectedRollbackException}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, noRollbackFor = QuotaExceededException.class)
public class PlanQuotaEnforcer {

    private final UsagePlanService usagePlanService;
    private final PlanTotalsService planTotalsService;
    private final Clock clock;

    public void checkLlm(UUID userId, LlmPurpose purpose) {
        check(userId, SliceKey.llm(purpose));
    }

    public void checkTool(UUID userId, String connectorCode, String toolName) {
        check(userId, SliceKey.tool(connectorCode, toolName));
    }

    private void check(UUID userId, SliceKey key) {
        UsagePlanService.PlanDefinition definition = usagePlanService.definition(userId);
        // The totals carry the window states they were computed with: a second read could see a
        // window that expired in between and disagree with the spend they already summed.
        PlanTotalsService.PlanUsage totals = planTotalsService.totals(userId);
        LocalDateTime now = LocalDateTime.now(clock);

        UsageWindowKind general = exhaustedGeneral(definition.limits(), totals);
        if (general != null && totals.state(general).active()) {
            LocalDateTime resetsAt = totals.state(general).resetsAt();
            throw refuse(userId, definition.plan(), general,
                    generalMessage(general, definition.plan(), resetsAt, now),
                    generalError(general, resetsAt));
        }
        // An exhausted general window that is inactive contributes zero spend; fall through to the
        // caps instead of returning, or an exhausted cap with an active window would be skipped.
        List<UsagePlanLimit> caps = definition.caps().stream()
                .filter(cap -> PlanCaps.covers(cap, key))
                .toList();
        UsagePlanLimit cap = exhaustedCap(caps, totals, false);
        if (cap == null) {
            cap = exhaustedCap(caps, totals, true);
        }
        if (cap != null) {
            WindowState state = totals.state(cap.getWindow());
            if (!state.active()) {
                return;
            }
            throw refuse(userId, definition.plan(), cap.getWindow(),
                    capMessage(cap.getWindow(), definition.plan(), target(cap),
                            state.resetsAt(), now),
                    capError(cap, state.resetsAt()));
        }
    }

    private static UsageWindowKind exhaustedGeneral(UsagePlanService.PlanLimits limits,
                                                  PlanTotalsService.PlanUsage totals) {
        List<UsageWindowKind> exhausted = new ArrayList<>();
        for (UsageWindowKind window : UsageWindowKind.values()) {
            BigDecimal used = totals.windows().get(window).points();
            if (used.compareTo(limits.of(window)) >= 0) {
                exhausted.add(window);
            }
        }
        return farther(exhausted);
    }

    /** The exhausted cap of one level, preferring the week when both of its windows are spent. */
    private static UsagePlanLimit exhaustedCap(List<UsagePlanLimit> caps,
                                               PlanTotalsService.PlanUsage totals, boolean group) {
        UsagePlanLimit farthest = null;
        for (UsagePlanLimit cap : caps) {
            if (PlanCaps.isGroup(cap) != group) {
                continue;
            }
            BigDecimal used = totals.points(cap.getWindow(), key -> PlanCaps.covers(cap, key));
            if (used.compareTo(cap.getLimitPoints()) >= 0
                    && (farthest == null || cap.getWindow() == UsageWindowKind.WEEK)) {
                farthest = cap;
            }
        }
        return farthest;
    }

    private static UsageWindowKind farther(List<UsageWindowKind> windows) {
        if (windows.contains(UsageWindowKind.WEEK)) {
            return UsageWindowKind.WEEK;
        }
        return windows.isEmpty() ? null : windows.get(0);
    }

    private static String target(UsagePlanLimit cap) {
        if (PlanCaps.isGroup(cap)) {
            return cap.getResource() == UsageResource.LLM ? "на модели" : "на инструменты";
        }
        return switch (cap.getResource()) {
            case LLM -> "на модели для " + QuotaTexts.purposeName(cap.getModelPurpose());
            case TOOL -> "на инструмент «"
                    + QuotaTexts.toolName(cap.getConnectorCode(), cap.getToolName()) + "»";
        };
    }

    private static String generalMessage(UsageWindowKind window, UsagePlan plan,
                                         LocalDateTime resetsAt, LocalDateTime now) {
        return QuotaTexts.windowName(window) + " лимит плана «" + plan.getName()
                + "» исчерпан. " + QuotaTexts.resetMoment(resetsAt, now);
    }

    private static String capMessage(UsageWindowKind window, UsagePlan plan, String target,
                                     LocalDateTime resetsAt, LocalDateTime now) {
        return QuotaTexts.windowName(window) + " лимит плана «" + plan.getName() + "» " + target
                + " исчерпан. Остальная часть плана доступна. "
                + QuotaTexts.resetMoment(resetsAt, now);
    }

    private static MessageError generalError(UsageWindowKind window, LocalDateTime resetsAt) {
        return new MessageError(MessageErrorCodes.PLAN_QUOTA_EXCEEDED, Map.of(
                "window", window.name(),
                "scope", "PLAN",
                "resetsAt", resetsAt.toInstant(ZoneOffset.UTC).toString()));
    }

    private static MessageError capError(UsagePlanLimit cap, LocalDateTime resetsAt) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("window", cap.getWindow().name());
        params.put("scope", "CAP");
        params.put("resetsAt", resetsAt.toInstant(ZoneOffset.UTC).toString());
        params.put("resource", cap.getResource().name());
        if (!PlanCaps.isGroup(cap)) {
            switch (cap.getResource()) {
                case LLM -> params.put("purpose", cap.getModelPurpose());
                case TOOL -> {
                    params.put("connectorCode", cap.getConnectorCode());
                    params.put("toolName", cap.getToolName());
                }
            }
        }
        return new MessageError(MessageErrorCodes.PLAN_QUOTA_EXCEEDED, params);
    }

    private static QuotaExceededException refuse(UUID userId, UsagePlan plan, UsageWindowKind window,
                                                 String message, MessageError error) {
        log.info("Plan quota exceeded plan={} window={} user={}", plan.getCode(), window, userId);
        return new QuotaExceededException(message, window, error);
    }
}
