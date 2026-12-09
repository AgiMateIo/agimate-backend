package ru.agimate.controlapi.service.usage.plan;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.PointsDistributionResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanAnalyticsListResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanAnalyticsResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePurposeSpendResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageToolSpendResponse;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.projections.PlanPurposeSpendRow;
import ru.agimate.controlapi.database.projections.PlanToolSpendRow;
import ru.agimate.controlapi.database.projections.PlanUserSpendRow;
import ru.agimate.controlapi.database.repositories.UsageQueryRepository;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanView;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Admin analytics over the usage journal: every plan with its assignment count, its platform spend
 * and the per-user distribution of that spend. A user without an assignment is attributed to the
 * system {@code free} plan, so the plans together cover the whole journal.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsagePlanAnalyticsService {

    static final Duration MAX_PERIOD = Duration.ofDays(366);

    private final UsagePlanService usagePlanService;
    private final UsageQueryRepository queryRepository;
    private final Clock clock;

    public UsagePlanAnalyticsListResponse analytics(LocalDateTime from, LocalDateTime to) {
        UsagePeriod period = UsagePeriod.resolve(from, to, LocalDateTime.now(clock), MAX_PERIOD);
        UUID freePlanId = usagePlanService.freePlan().getId();
        Map<UUID, List<PlanUserSpendRow>> users = group(
                queryRepository.planUserSpend(period.from(), period.to(), freePlanId),
                PlanUserSpendRow::planId);
        Map<UUID, List<PlanPurposeSpendRow>> purposes = group(
                queryRepository.planPurposeSpend(period.from(), period.to(), freePlanId),
                PlanPurposeSpendRow::planId);
        Map<UUID, List<PlanToolSpendRow>> tools = group(
                queryRepository.planToolSpend(period.from(), period.to(), freePlanId),
                PlanToolSpendRow::planId);
        List<UsagePlanAnalyticsResponse> plans = usagePlanService.list().stream()
                .map(view -> response(view,
                        users.getOrDefault(view.plan().getId(), List.of()),
                        purposes.getOrDefault(view.plan().getId(), List.of()),
                        tools.getOrDefault(view.plan().getId(), List.of())))
                .toList();
        return new UsagePlanAnalyticsListResponse(period.from(), period.to(), plans);
    }

    private static UsagePlanAnalyticsResponse response(PlanView view, List<PlanUserSpendRow> users,
                                                       List<PlanPurposeSpendRow> purposes,
                                                       List<PlanToolSpendRow> tools) {
        // A BYOK-only user has a row but no platform spend: active means platform calls, not
        // any journal activity, so their points stay out of the distribution.
        List<PlanUserSpendRow> active = users.stream()
                .filter(row -> row.platformCalls() > 0)
                .toList();
        List<BigDecimal> activePoints = active.stream()
                .map(PlanUserSpendRow::platformPoints)
                .toList();
        return new UsagePlanAnalyticsResponse(
                view.plan().getId(),
                view.plan().getCode(),
                view.plan().getName(),
                view.assignments(),
                active.size(),
                sum(users, PlanUserSpendRow::platformPoints),
                users.stream().mapToLong(PlanUserSpendRow::platformCalls).sum(),
                sum(users, PlanUserSpendRow::byokPoints),
                users.stream().mapToLong(PlanUserSpendRow::byokCalls).sum(),
                PointsDistributionResponse.from(Percentiles.of(activePoints)),
                purposes.stream()
                        .map(row -> new UsagePurposeSpendResponse(
                                LlmPurpose.byNameOrNull(row.modelPurpose()),
                                row.points(), row.calls()))
                        .toList(),
                tools.stream()
                        .map(row -> new UsageToolSpendResponse(
                                row.connectorCode(), row.toolName(), row.points(), row.calls()))
                        .toList());
    }

    private static <T> Map<UUID, List<T>> group(List<T> rows, Function<T, UUID> planId) {
        return rows.stream().collect(Collectors.groupingBy(planId));
    }

    private static BigDecimal sum(List<PlanUserSpendRow> rows,
                                  Function<PlanUserSpendRow, BigDecimal> value) {
        return rows.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
