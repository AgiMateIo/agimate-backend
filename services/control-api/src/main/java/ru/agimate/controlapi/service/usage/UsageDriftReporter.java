package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.entities.UsageBalance;
import ru.agimate.controlapi.database.entities.UsageLog;
import ru.agimate.controlapi.database.entities.UsageWindow;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;
import ru.agimate.controlapi.database.repositories.UsageWindowRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Reports balances whose points or tokens disagree with the journal. Reporting is the whole job: a
 * balance is a cache of the journal, and rewriting it here would hide the bug that produced the
 * drift. The journal is summed with the meter's own slice key and the window's raw anchor, so a
 * second definition of either cannot arise.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class UsageDriftReporter {

    private final UsageBalanceRepository balanceRepository;
    private final UsageWindowRepository windowRepository;
    private final UsageLogRepository logRepository;

    /** @return the number of balance rows that disagreed with the journal */
    public int report(LocalDateTime from, LocalDateTime now) {
        // Membership is defined by the anchor, not an upper bound, which is why `now` is unused.
        List<UsageBalance> balances = balanceRepository.findByUpdatedAtGreaterThanEqual(from);
        if (balances.isEmpty()) {
            return 0;
        }
        Set<UUID> userIds = balances.stream()
                .map(UsageBalance::getUserId)
                .collect(Collectors.toSet());
        // Raw anchors, not WindowState: an expired window still has to be checked against its row.
        Map<WindowKey, LocalDateTime> anchors = new HashMap<>();
        for (UsageWindow window : windowRepository.findByUserIdIn(userIds)) {
            anchors.put(new WindowKey(window.getUserId(), window.getWindow()), window.getOpenedAt());
        }
        LocalDateTime minAnchor = null;
        for (UsageBalance balance : balances) {
            LocalDateTime anchor = anchors.get(WindowKey.of(balance));
            if (anchor != null && (minAnchor == null || anchor.isBefore(minAnchor))) {
                minAnchor = anchor;
            }
        }
        if (minAnchor == null) {
            return 0;
        }

        Map<SliceKey, List<UsageLog>> journal = new HashMap<>();
        for (UsageLog row : logRepository
                .findByUserIdInAndCreatedAtGreaterThanEqual(userIds, minAnchor)) {
            journal.computeIfAbsent(SliceKey.of(row), key -> new ArrayList<>()).add(row);
        }

        int mismatches = 0;
        for (UsageBalance balance : balances) {
            LocalDateTime anchor = anchors.get(WindowKey.of(balance));
            if (anchor == null) {
                continue;
            }
            // One malformed row must not abort the report of the rest.
            try {
                JournalSum sum = JournalSum.of(journal.getOrDefault(SliceKey.of(balance), List.of()),
                        anchor);
                if (!sum.matches(balance)) {
                    mismatches++;
                    log.warn("Usage balance {} drift: {} (user {}, window {}) holds {} points / {} "
                                    + "tokens, journal since {} has {} / {}",
                            balance.getId(), scope(balance), balance.getUserId(), balance.getWindow(),
                            balance.getPoints(), balance.getTokens(), anchor, sum.points(),
                            sum.tokens());
                }
            } catch (Exception e) {
                log.warn("Failed to compare usage balance {} with the journal: {}",
                        balance.getId(), e.getClass().getSimpleName());
            }
        }
        return mismatches;
    }

    private static long journalTokens(UsageLog row) {
        return orZero(row.getInputTokens()) + orZero(row.getOutputTokens())
                + orZero(row.getCacheWriteTokens());
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static long orZero(Integer value) {
        return value == null ? 0L : value;
    }

    /** Ids and amounts only; a tool slice is identified by its tool, an LLM one by provider/purpose. */
    private static String scope(UsageBalance balance) {
        return balance.getResource() == UsageResource.TOOL
                ? balance.getResource() + " " + balance.getConnectorCode() + "." + balance.getToolName()
                : balance.getResource() + " " + balance.getProviderId() + "/" + balance.getModelPurpose();
    }

    /** The (user, window) pair whose anchor bounds the journal rows of one balance. */
    private record WindowKey(UUID userId, UsageWindowKind window) {

        static WindowKey of(UsageBalance balance) {
            return new WindowKey(balance.getUserId(), balance.getWindow());
        }
    }

    /** The key the meter writes a balance row with; the same fields on a journal row select it. */
    private record SliceKey(
            UUID userId,
            UsagePayer payer,
            UUID providerId,
            UsageResource resource,
            String modelPurpose,
            String connectorCode,
            String toolName) {

        static SliceKey of(UsageBalance balance) {
            return new SliceKey(balance.getUserId(), balance.getPayer(), balance.getProviderId(),
                    balance.getResource(), balance.getModelPurpose(), balance.getConnectorCode(),
                    balance.getToolName());
        }

        static SliceKey of(UsageLog row) {
            return new SliceKey(row.getUserId(), row.getPayer(), row.getProviderId(), row.getResource(),
                    row.getModelPurpose(), row.getConnectorCode(), row.getToolName());
        }
    }

    private record JournalSum(BigDecimal points, long tokens) {

        static JournalSum of(List<UsageLog> rows, LocalDateTime anchor) {
            BigDecimal points = BigDecimal.ZERO;
            long tokens = 0;
            for (UsageLog row : rows) {
                if (row.getCreatedAt().isBefore(anchor)) {
                    continue;
                }
                points = points.add(orZero(row.getPoints()));
                tokens += journalTokens(row);
            }
            return new JournalSum(points, tokens);
        }

        /** {@code compareTo}: a numeric column and a SUM agree at any scale. */
        boolean matches(UsageBalance balance) {
            return balance.getPoints().compareTo(points) == 0 && balance.getTokens() == tokens;
        }
    }
}
