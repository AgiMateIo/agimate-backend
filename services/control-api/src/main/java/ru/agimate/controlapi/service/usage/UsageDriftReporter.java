package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.projections.UsageDriftRowProjection;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;

import java.time.LocalDateTime;

/**
 * Reports balances whose points or tokens disagree with the journal. Reporting is the whole job: a
 * balance is a cache of the journal, and rewriting it here would hide the bug that produced the
 * drift. The journal is summed in SQL with the meter's own slice key and the window's raw anchor,
 * so a second definition of either cannot arise.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UsageDriftReporter {

    private final UsageBalanceRepository balanceRepository;

    /** @return the number of balance rows that disagreed with the journal */
    public int report(LocalDateTime from) {
        int mismatches = 0;
        for (UsageDriftRowProjection row : balanceRepository.findDriftRows(from)) {
            // One malformed row must not abort the report of the rest.
            try {
                if (!matches(row)) {
                    mismatches++;
                    log.warn("Usage balance {} drift: {} (user {}, window {}) holds {} points / {} "
                                    + "tokens, journal has {} / {}",
                            row.getId(), scope(row), row.getUserId(), row.getWindowKind(),
                            row.getPoints(), row.getTokens(), row.getJournalPoints(),
                            row.getJournalTokens());
                }
            } catch (Exception e) {
                log.warn("Failed to compare usage balance {} with the journal: {}",
                        row.getId(), e.getClass().getSimpleName());
            }
        }
        return mismatches;
    }

    /** {@code compareTo}: a numeric column and a SUM agree at any scale. */
    private static boolean matches(UsageDriftRowProjection row) {
        return row.getPoints().compareTo(row.getJournalPoints()) == 0
                && row.getTokens().longValue() == row.getJournalTokens().longValue();
    }

    /** Ids and amounts only; a tool slice is identified by its tool, an LLM one by its resource. */
    private static String scope(UsageDriftRowProjection row) {
        String value = "TOOL".equals(row.getResource())
                ? row.getResource() + " " + row.getConnectorCode() + "." + row.getToolName()
                : row.getResource();
        // connector_code/tool_name come from an MCP server; a CR/LF must not forge log lines.
        return value == null ? "" : value.replace('\r', '_').replace('\n', '_');
    }
}
