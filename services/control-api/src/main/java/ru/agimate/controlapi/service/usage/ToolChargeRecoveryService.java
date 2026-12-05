package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import ru.agimate.controlapi.abac.AccessEffect;
import ru.agimate.controlapi.database.entities.ToolCallLog;
import ru.agimate.controlapi.database.repositories.UsageQueryRepository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Re-charges a finished tool call whose journal row never landed — the process died between the
 * tool having been paid for and the meter writing. The journal key makes a retry idempotent, so a
 * call that was charged after all is simply skipped. Free calls write nothing and are left alone.
 *
 * <p>A call that never ran is never charged: the query already excludes errored and ABAC-refused
 * rows, and the same predicate is re-applied here so a stale or hand-edited query cannot bill a
 * failed call.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolChargeRecoveryService {

    private final UsageQueryRepository queryRepository;
    private final ToolPricer toolPricer;
    private final UsageMeter usageMeter;

    /** @return how many calls were actually journaled (a duplicate or a free call is not one) */
    public int recover(LocalDateTime from, int limit) {
        List<ToolCallLog> rows =
                queryRepository.findUnchargedToolCalls(from, UsageCallIds.TOOL_PREFIX, limit);
        int charged = 0;
        for (ToolCallLog row : rows) {
            try {
                if (!ranSuccessfully(row)) {
                    continue;
                }
                // The meter's boolean cannot tell a free call from a charged one, but the caller
                // has to report what was charged — so the tariff decides before the meter is asked.
                if (!toolPricer.toolPrice(row.getConnectorCode(), row.getName()).billable()) {
                    continue;
                }
                boolean duplicate = usageMeter.recordTool(new ToolUsageReport(
                        row.getId(), row.getUserId(), row.getAgentId(), row.getRunId(),
                        row.getConnectionId(), row.getConnectorCode(), row.getName(),
                        row.getFinishAt()));
                if (!duplicate) {
                    charged++;
                }
            } catch (Exception e) {
                // Ids only: a JDBC message can carry SQL and its parameters. The row stays
                // uncharged and the next run retries it.
                log.warn("Failed to recover charge of tool call {} (connector {}): {}",
                        row.getId(), row.getConnectorCode(), e.getClass().getSimpleName());
            }
        }
        return charged;
    }

    /** Same predicate as the repository query: only a call that ran and was not refused is billable. */
    private static boolean ranSuccessfully(ToolCallLog row) {
        return row.getError() == null
                && (row.getAccessEffect() == null || row.getAccessEffect() == AccessEffect.ALLOW);
    }
}
