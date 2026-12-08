package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;
import ru.agimate.controlapi.service.LlmProviderService;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * The single write path of usage accounting: one journal row and one balance row per window, in one
 * transaction. The journal insert is the idempotency gate — the balances are touched only when it
 * inserted a new row, so a replayed call is never counted twice.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UsageMeter {

    private final UsageLogRepository logRepository;
    private final UsageBalanceRepository balanceRepository;
    private final UsageWindowService windowService;
    private final LlmProviderRepository providerRepository;
    private final LlmPricer llmPricer;
    private final ToolPricer toolPricer;
    private final MoneyToPoints moneyToPoints;
    private final UsageProperties properties;
    private final Clock clock;

    /**
     * @return {@code true} when {@code callId} had already been accounted — nothing was written
     */
    @Transactional
    public boolean recordLlm(LlmUsageReport report) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime occurredAt = report.occurredAt() != null ? report.occurredAt() : now;
        // Derived here rather than passed in: no caller has to decide who pays, and none can forget.
        UsagePayer payer = providerRepository.findById(report.providerId())
                .map(p -> LlmProviderService.isPlatform(p) ? UsagePayer.PLATFORM : UsagePayer.USER)
                .orElseGet(() -> warnAndUser("provider " + report.providerId() + " is gone"));
        LlmPrice price = llmPricer.llmPrice(report.providerId(), report.model());
        Points points = price.pointsFor(report.inputTokens(), report.outputTokens(),
                orZero(report.cacheReadTokens()), orZero(report.cacheWriteTokens()));
        PricingMode mode = price.mode();

        // The provider's own amount wins over every table: it is the only price that is not a guess.
        BigDecimal costRub = report.reportedCostRub();
        BigDecimal rubPerUsd = null;
        if (costRub != null) {
            Optional<Points> reported = moneyToPoints.reported(costRub);
            if (reported.isPresent()) {
                points = reported.get();
                mode = PricingMode.REPORTED;
                rubPerUsd = properties.getRubPerUsd();
            }
        }

        return record(new UsageCharge(
                report.callId(), report.runId(), report.agentId(), report.userId(),
                UsageResource.LLM, report.providerId(), report.model(), report.purpose(),
                null, null, null,
                report.inputTokens(), report.outputTokens(),
                report.cacheReadTokens(), report.cacheWriteTokens(),
                points, mode, costRub, rubPerUsd, occurredAt, payer), now);
    }

    /**
     * @return {@code true} when the tool call had already been accounted — nothing was written;
     *         {@code false} when it was written or is free
     */
    @Transactional
    public boolean recordTool(ToolUsageReport report) {
        ToolPrice price = toolPricer.toolPrice(report.connectorCode(), report.toolName());
        if (!price.billable()) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime occurredAt = report.occurredAt() != null ? report.occurredAt() : now;
        return record(new UsageCharge(
                UsageCallIds.tool(report.toolCallId()), report.runId(), report.agentId(), report.userId(),
                UsageResource.TOOL, null, null, null,
                report.connectorCode(), report.toolName(), connectionId(report.connectionId()),
                0, 0, null, null,
                price.points(), price.mode(), null, null, occurredAt, UsagePayer.PLATFORM), now);
    }

    /**
     * @return {@code true} when the call was already accounted — the journal row landed before, so
     *         no window was touched; {@code false} when the row and the balances were written
     */
    private boolean record(UsageCharge charge, LocalDateTime now) {
        String purpose = charge.modelPurpose() == null ? null : charge.modelPurpose().name();
        int inserted = logRepository.insertCharge(
                charge.callId(), charge.runId(), charge.agentId(), charge.userId(),
                charge.providerId(), charge.model(),
                charge.inputTokens(), charge.outputTokens(),
                charge.cacheReadTokens(), charge.cacheWriteTokens(),
                charge.resource().name(), purpose, charge.connectorCode(), charge.toolName(),
                charge.connectionId(), charge.points().toBigDecimal(), charge.pricingMode().name(),
                charge.costRub(), charge.rubPerUsd(), charge.occurredAt(), charge.payer().name());
        if (inserted == 0) {
            return true;
        }

        UsageWindowService.Anchors anchors = windowService.open(charge.userId(), charge.occurredAt(), now);
        long tokens = (long) charge.inputTokens() + charge.outputTokens() + orZero(charge.cacheWriteTokens());
        // A window anchored after the charge is a later window: the charge belongs to the journal
        // only, so "balance = journal since the anchor" stays exact.
        for (UsageWindowKind kind : UsageWindowKind.values()) {
            LocalDateTime anchor = switch (kind) {
                case FIVE_HOURS -> anchors.fiveHours();
                case WEEK -> anchors.week();
                // No default on purpose: a third window must fail to compile, not silently use a
                // neighbour's anchor.
            };
            if (anchor == null) {
                // Should be impossible after open(), so make the broken invariant visible at once.
                log.warn("Usage window {} has no anchor for user {} on call {}; skipping its balance",
                        kind, charge.userId(), charge.callId());
                continue;
            }
            if (!charge.occurredAt().isBefore(anchor)) {
                balanceRepository.upsert(charge.userId(), kind, charge.payer(), charge.providerId(),
                        charge.resource(), purpose, charge.connectorCode(), charge.toolName(),
                        charge.points().toBigDecimal(), tokens, 1, now);
            }
        }
        return false;
    }

    /**
     * An unknown payer never fails a charge: the call has already happened, and the honest answer
     * is that the user's own key paid for it. The row leaves the plan, and the log keeps the id.
     */
    private static UsagePayer warnAndUser(String reason) {
        log.warn("Usage payer falls back to USER: {}", reason);
        return UsagePayer.USER;
    }

    /** The tool call log carries the connection id as text; a malformed one must not fail billing. */
    private static UUID connectionId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static long orZero(Integer tokens) {
        return tokens == null ? 0L : tokens;
    }
}
