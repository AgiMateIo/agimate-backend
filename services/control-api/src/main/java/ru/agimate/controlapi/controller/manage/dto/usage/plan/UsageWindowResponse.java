package ru.agimate.controlapi.controller.manage.dto.usage.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "One window: its limit, spend and the breakdown of the spend")
public record UsageWindowResponse(
        @Schema(description = "Window")
        UsageWindowKind window,

        @Schema(description = "Start of the window in UTC: the anchor charge that opened it; "
                + "null when the window is not open")
        LocalDateTime windowStart,

        @Schema(description = "Moment the window resets in UTC; null when the window is not open")
        LocalDateTime resetAt,

        @Schema(description = "Limit of the window in points")
        BigDecimal limitPoints,

        @Schema(description = "Platform spend of the window in points")
        BigDecimal usedPoints,

        @Schema(description = "limitPoints minus usedPoints; negative when the soft quota was overspent")
        BigDecimal remainingPoints,

        @Schema(description = "usedPoints as a percentage of limitPoints; above 100 on overspend")
        BigDecimal percentOfLimit,

        @Schema(description = "Caps that apply to a whole resource, with the spend they cover")
        List<UsageGroupResponse> groups,

        @Schema(description = "Spend by model purpose; a null purpose is the historical «other» bucket")
        List<UsagePurposeResponse> purposes,

        @Schema(description = "Spend by connector tool")
        List<UsageToolResponse> tools
) {
}
