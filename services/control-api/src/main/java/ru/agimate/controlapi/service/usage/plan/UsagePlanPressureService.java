package ru.agimate.controlapi.service.usage.plan;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.PointsDistributionResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanPressureResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanPressureUserResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageWindowPressureResponse;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.projections.PlanUserPeakRow;
import ru.agimate.controlapi.database.repositories.UsageQueryRepository;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanView;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * How close the users of one plan are to its limits: each window counts the users whose sliding
 * peak reaches the limit and describes the peaks as a distribution instead of a single average.
 * The peak scan starts a week before the period, because a weekly peak may open inside it.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsagePlanPressureService {

    static final Duration MAX_PERIOD = Duration.ofDays(92);

    private final UsagePlanService usagePlanService;
    private final UsageQueryRepository queryRepository;
    private final Clock clock;

    public UsagePlanPressureResponse pressure(UUID planId, LocalDateTime from, LocalDateTime to) {
        UsagePeriod period = UsagePeriod.resolve(from, to, LocalDateTime.now(clock), MAX_PERIOD);
        PlanView view = usagePlanService.view(planId);
        UUID freePlanId = usagePlanService.freePlan().getId();
        List<PlanUserPeakRow> rows = queryRepository.planUserPeaks(planId, freePlanId,
                period.from(), period.from().minus(UsageWindowKind.WEEK.duration()), period.to());
        return new UsagePlanPressureResponse(view.plan().getId(), view.plan().getCode(),
                view.plan().getName(), period.from(), period.to(),
                window(UsageWindowKind.FIVE_HOURS, view, rows),
                window(UsageWindowKind.WEEK, view, rows),
                rows.stream().map(UsagePlanPressureUserResponse::from).toList());
    }

    private static UsageWindowPressureResponse window(UsageWindowKind kind, PlanView view,
                                                      List<PlanUserPeakRow> rows) {
        BigDecimal limit = view.limits().of(kind);
        List<BigDecimal> peaks = rows.stream().map(row -> peak(row, kind)).toList();
        long exhausted = peaks.stream().filter(peak -> peak.compareTo(limit) >= 0).count();
        BigDecimal share = peaks.isEmpty()
                ? BigDecimal.ZERO.setScale(2)
                : BigDecimal.valueOf(100 * exhausted)
                        .divide(BigDecimal.valueOf(peaks.size()), 2, RoundingMode.HALF_UP);
        return new UsageWindowPressureResponse(kind, limit, exhausted, share,
                PointsDistributionResponse.from(Percentiles.of(peaks)));
    }

    private static BigDecimal peak(PlanUserPeakRow row, UsageWindowKind kind) {
        return switch (kind) {
            case FIVE_HOURS -> row.peak5h();
            case WEEK -> row.peakWeek();
        };
    }
}
