package ru.agimate.controlapi.service.usage.plan;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.UsageBalance;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.service.usage.UsageWindowService;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Plan spend over both anchored windows, read from the balance rows the meter writes. A row of a
 * window that is not open contributes nothing: its spend is already past the reset and must not
 * keep blocking. Rows merge on {@link SliceKey} across providers, so one provider's split cannot
 * hide spend from a plan-wide limit.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PlanTotalsService {

    private final UsageBalanceRepository balanceRepository;
    private final UsageWindowService windowService;
    private final Clock clock;

    /** Spend of one slice over a window. */
    public record WindowSum(BigDecimal points, long calls) {
    }

    /** One slice's spend over both windows, merged from the balance rows. */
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

    /** The product of the service: window states, window totals and the per-slice rows they sum. */
    public record PlanUsage(Map<UsageWindowKind, WindowState> states,
                            Map<UsageWindowKind, WindowSum> windows, List<Row> rows) {

        /** The state of {@code window} at the instant the totals were computed. */
        public WindowState state(UsageWindowKind window) {
            return states.get(window);
        }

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
        Map<UsageWindowKind, WindowState> states = windowService.states(userId, now);

        Map<SliceKey, Row> merged = new LinkedHashMap<>();
        for (UsageBalance balance : balanceRepository.findByUserIdAndPayerOrderByWindow(userId,
                UsagePayer.PLATFORM)) {
            if (!states.get(balance.getWindow()).active()) {
                continue;
            }
            SliceKey key = new SliceKey(balance.getResource(), balance.getModelPurpose(),
                    balance.getConnectorCode(), balance.getToolName());
            merged.merge(key, rowOf(key, balance), Row::plus);
        }

        List<Row> rows = List.copyOf(merged.values());
        return new PlanUsage(states, Map.of(
                UsageWindowKind.FIVE_HOURS, windowSum(rows, UsageWindowKind.FIVE_HOURS),
                UsageWindowKind.WEEK, windowSum(rows, UsageWindowKind.WEEK)), rows);
    }

    /** A balance row knows its own window only, so the other window's half stays zero. */
    private static Row rowOf(SliceKey key, UsageBalance balance) {
        return switch (balance.getWindow()) {
            case FIVE_HOURS -> new Row(key, balance.getPoints(), balance.getRequests(),
                    BigDecimal.ZERO, 0);
            case WEEK -> new Row(key, BigDecimal.ZERO, 0, balance.getPoints(),
                    balance.getRequests());
        };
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
