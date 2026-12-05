package ru.agimate.controlapi.controller.manage.dto.usage;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.projections.BreakdownRow;

import java.math.BigDecimal;

@Schema(description = "One row of a usage breakdown")
public record UsageBreakdownRowResponse(
        @Schema(description = "Agent ID, model or connection ID, depending on groupBy")
        String key,

        @Schema(description = "Points spent in the group")
        BigDecimal points,

        @Schema(description = "Tokens consumed in the group")
        long tokens,

        @Schema(description = "Number of calls in the group")
        long calls
) {
    public static UsageBreakdownRowResponse from(BreakdownRow row) {
        return new UsageBreakdownRowResponse(row.key(), row.points(), row.tokens(), row.calls());
    }
}
