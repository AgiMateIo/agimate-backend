package ru.agimate.controlapi.controller.manage;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageBreakdownRowResponse;
import ru.agimate.controlapi.service.usage.BreakdownGroup;
import ru.agimate.controlapi.service.usage.UsageBreakdownService;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(ManageUsageBreakdownController.PATH)
@RequiredArgsConstructor
@Tag(name = "Usage Breakdown", description = "Own usage journal grouped by agent, model or connection")
public class ManageUsageBreakdownController {

    public static final String PATH = "/manage/usage-breakdown";

    private final UsageBreakdownService usageBreakdownService;
    private final Clock clock;

    @Operation(summary = "Usage breakdown for the current user",
            description = "?groupBy=AGENT|MODEL|CONNECTION; from is an ISO date-time, defaulting to "
                    + "30 days ago (UTC)")
    @GetMapping("/")
    public SuccessResponse<List<UsageBreakdownRowResponse>> breakdown(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @RequestParam BreakdownGroup groupBy,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime from
    ) {
        LocalDateTime since = from != null ? from : LocalDateTime.now(clock).minusDays(30);
        return SuccessResponse.ok(usageBreakdownService
                .breakdown(groupBy, UUID.fromString(principal.id()), since).stream()
                .map(UsageBreakdownRowResponse::from)
                .toList());
    }
}
