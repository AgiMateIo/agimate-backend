package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.repositories.LlmUsageLogRepository;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * The single write path of usage accounting: one journal row and one bucket upsert per charge, in
 * one transaction. The journal insert is the idempotency gate — the bucket is touched only when it
 * inserted a new row, so a replayed call is never counted twice.
 */
@Service
@RequiredArgsConstructor
public class UsageMeter {

    private final LlmUsageLogRepository logRepository;
    private final UsageCounterRepository counterRepository;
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
        LocalDateTime occurredAt = report.occurredAt() != null ? report.occurredAt() : LocalDateTime.now(clock);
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
                points, mode, costRub, rubPerUsd, occurredAt));
    }

    /**
     * @return {@code true} when the tool call had already been accounted — nothing was written;
     *         {@code false} when it was written or is free
     */
    @Transactional
    public boolean recordTool(ToolUsageReport report) {
        ToolPrice price = toolPricer.toolPrice(report.connectorCode(), report.toolName());
        if (price.mode() == PricingMode.FREE || price.points().toBigDecimal().signum() == 0) {
            return false;
        }
        LocalDateTime occurredAt = report.occurredAt() != null ? report.occurredAt() : LocalDateTime.now(clock);
        return record(new UsageCharge(
                UsageCallIds.tool(report.toolCallId()), report.runId(), report.agentId(), report.userId(),
                UsageResource.TOOL, null, null, null,
                report.connectorCode(), report.toolName(), connectionId(report.connectionId()),
                0, 0, null, null,
                price.points(), price.mode(), null, null, occurredAt));
    }

    /**
     * @return {@code true} when the call was already accounted — the journal row landed before, so
     *         the bucket was left alone; {@code false} when the row and the bucket were written
     */
    private boolean record(UsageCharge charge) {
        LocalDateTime bucketStart = UsageBucket.startOf(charge.occurredAt());
        String purpose = charge.modelPurpose() == null ? null : charge.modelPurpose().name();
        int inserted = logRepository.insertCharge(
                charge.callId(), charge.runId(), charge.agentId(), charge.userId(),
                charge.providerId(), charge.model(),
                charge.inputTokens(), charge.outputTokens(),
                charge.cacheReadTokens(), charge.cacheWriteTokens(),
                charge.resource().name(), purpose, charge.connectorCode(), charge.toolName(),
                charge.connectionId(), charge.points().toBigDecimal(), charge.pricingMode().name(),
                charge.costRub(), charge.rubPerUsd(), charge.occurredAt());
        if (inserted == 0) {
            return true;
        }

        long tokens = (long) charge.inputTokens() + charge.outputTokens() + orZero(charge.cacheWriteTokens());
        counterRepository.increment(charge.providerId(), charge.resource().name(), purpose,
                charge.connectorCode(), charge.toolName(), charge.userId(), bucketStart,
                charge.points().toBigDecimal(), tokens, 1);
        return false;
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
