package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.entities.UsageLog;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Schema(description = "One row of the usage journal, as recorded; reference labels are left to the client")
public record UsageLogRowResponse(
        @Schema(description = "Journal row ID")
        UUID id,

        @Schema(description = "Call idempotency key: the LLM call's workflow id or the tool: id")
        String callId,

        @Schema(description = "Agent run that produced the call; null when the worker did not know it")
        UUID runId,

        @Schema(description = "User the call is attributed to")
        UUID userId,

        @Schema(description = "Agent the call is attributed to")
        UUID agentId,

        @Schema(description = "LLM provider; null for tool rows")
        UUID providerId,

        @Schema(description = "Model name; null for tool rows")
        String model,

        @Schema(description = "Model purpose the call was priced under")
        String modelPurpose,

        @Schema(description = "What the call spent: LLM or TOOL")
        UsageResource resource,

        @Schema(description = "Connector code; null for LLM rows")
        String connectorCode,

        @Schema(description = "Tool name; null for LLM rows")
        String toolName,

        @Schema(description = "Connector instance (connections.id) that served the call")
        UUID connectionId,

        @Schema(description = "Points charged; null on historical rows")
        BigDecimal points,

        @Schema(description = "How the points were obtained")
        PricingMode pricingMode,

        @Schema(description = "Provider-stated cost in rubles")
        BigDecimal costRub,

        @Schema(description = "Prompt tokens")
        Integer inputTokens,

        @Schema(description = "Generated tokens")
        Integer outputTokens,

        @Schema(description = "Tokens served from the provider's prompt cache; null on historical rows")
        Integer cacheReadTokens,

        @Schema(description = "Tokens written into the provider's prompt cache; null on historical rows")
        Integer cacheWriteTokens,

        @Schema(description = "Who paid: PLATFORM counts towards the plan, USER is the user's own key")
        UsagePayer payer,

        @Schema(description = "When the call was recorded, UTC")
        LocalDateTime createdAt
) {
    public static UsageLogRowResponse from(UsageLog log) {
        return new UsageLogRowResponse(
                log.getId(),
                log.getCallId(),
                log.getRunId(),
                log.getUserId(),
                log.getAgentId(),
                log.getProviderId(),
                log.getModel(),
                log.getModelPurpose(),
                log.getResource(),
                log.getConnectorCode(),
                log.getToolName(),
                log.getConnectionId(),
                log.getPoints(),
                log.getPricingMode(),
                log.getCostRub(),
                log.getInputTokens(),
                log.getOutputTokens(),
                log.getCacheReadTokens(),
                log.getCacheWriteTokens(),
                log.getPayer(),
                log.getCreatedAt()
        );
    }
}
