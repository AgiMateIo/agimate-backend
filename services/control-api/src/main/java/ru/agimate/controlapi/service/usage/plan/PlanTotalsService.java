package ru.agimate.controlapi.service.usage.plan;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.projections.PlanUsageRowProjection;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;
import ru.agimate.controlapi.service.usage.WindowBounds;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Plan spend over both sliding windows: whole 3-hour buckets plus the journal tails their bounds
 * leave uncovered, the same technique as {@code UsageTotalsService}. The windows are nested, so one
 * counter query gives both sums; the tail query is always issued because seven days are a multiple
 * of three hours while five hours are not, so the two windows never align together.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PlanTotalsService {

    private final UsageCounterRepository counterRepository;
    private final UsageLogRepository logRepository;
    private final Clock clock;

    /** Spend of one slice over a window. */
    public record WindowSum(BigDecimal points, long calls) {
    }

    /** One slice's spend over both windows, merged from the counter and journal rows. */
    public record Row(SliceKey key, BigDecimal points5h, long calls5h, BigDecimal pointsWeek,
                      long callsWeek) {

        public BigDecimal points(UsageWindowKind window) {
            return switch (window) {
                case FIVE_HOURS -> points5h;
                case WEEK -> pointsWeek;
            };
        }

        public long calls(UsageWindowKind window) {
            return switch (window) {
                case FIVE_HOURS -> calls5h;
                case WEEK -> callsWeek;
            };
        }

        Row plus(Row other) {
            return new Row(key, points5h.add(other.points5h), calls5h + other.calls5h,
                    pointsWeek.add(other.pointsWeek), callsWeek + other.callsWeek);
        }
    }

    /** The product of the service: window totals and the per-slice rows they are the sum of. */
    public record PlanUsage(Map<UsageWindowKind, WindowSum> windows, List<Row> rows) {

        /** Points of the rows {@code predicate} matches — how a cap is compared with its slices. */
        public BigDecimal points(UsageWindowKind window, Predicate<SliceKey> predicate) {
            return rows.stream()
                    .filter(row -> predicate.test(row.key()))
                    .map(row -> row.points(window))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    public PlanUsage totals(UUID userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        WindowBounds fiveHours = WindowBounds.of(now, UsageWindowKind.FIVE_HOURS.duration());
        WindowBounds week = WindowBounds.of(now, UsageWindowKind.WEEK.duration());

        Map<SliceKey, Row> merged = new LinkedHashMap<>();
        merge(merged, counterRepository.planRows(userId, week.firstFullBucket(),
                week.currentBucket(), fiveHours.firstFullBucket()));
        merge(merged, logRepository.planTail(userId, fiveHours.start(),
                fiveHours.firstFullBucket(), week.start(), week.firstFullBucket()));

        List<Row> rows = List.copyOf(merged.values());
        return new PlanUsage(Map.of(
                UsageWindowKind.FIVE_HOURS, windowSum(rows, UsageWindowKind.FIVE_HOURS),
                UsageWindowKind.WEEK, windowSum(rows, UsageWindowKind.WEEK)), rows);
    }

    private static void merge(Map<SliceKey, Row> merged, List<PlanUsageRowProjection> rows) {
        for (PlanUsageRowProjection row : rows) {
            SliceKey key = new SliceKey(UsageResource.valueOf(row.getResource()),
                    row.getModelPurpose(), row.getConnectorCode(), row.getToolName());
            Row slice = new Row(key, row.getPoints5h(), row.getCalls5h(),
                    row.getPointsWeek(), row.getCallsWeek());
            merged.merge(key, slice, Row::plus);
        }
    }

    private static WindowSum windowSum(List<Row> rows, UsageWindowKind window) {
        BigDecimal points = BigDecimal.ZERO;
        long calls = 0;
        for (Row row : rows) {
            points = points.add(row.points(window));
            calls += row.calls(window);
        }
        return new WindowSum(points, calls);
    }
}
