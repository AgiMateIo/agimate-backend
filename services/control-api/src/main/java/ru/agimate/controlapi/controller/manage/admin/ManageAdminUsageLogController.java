package ru.agimate.controlapi.controller.manage.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.PageResponse;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageLogRowResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageLogSortField;
import ru.agimate.controlapi.controller.manage.dto.usage.UsagePayerFilter;
import ru.agimate.controlapi.service.usage.UsageLogQueryService;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * The raw usage journal. Support answers "why did the user spend that much" from these rows, and
 * future aggregates are built on top of the same log; the page reads it as recorded and recomputes
 * nothing. The path is the gate: {@code /manage/admin} requires {@code ROLE_ADMIN}.
 */
@RestController
@RequestMapping(ManageAdminUsageLogController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: usage log",
        description = "The raw usage journal with payer, user, agent and period filters (ADMIN)")
public class ManageAdminUsageLogController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/usage-log";

    private final UsageLogQueryService usageLogQueryService;

    @Operation(summary = "List usage journal rows",
            description = "Newest first by default; payer defaults to PLATFORM, ALL drops the filter. "
                    + "The period is half-open and UTC: from is inclusive, to is exclusive; from >= to "
                    + "is a 400, not an empty page")
    @GetMapping("/")
    public SuccessResponse<PageResponse<UsageLogRowResponse>> list(
            @RequestParam(defaultValue = "PLATFORM") UsagePayerFilter payer,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) UUID agentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime to,
            @RequestParam(defaultValue = "CREATED_AT") UsageLogSortField sort,
            @RequestParam(defaultValue = "DESC") Sort.Direction direction,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return SuccessResponse.ok(PageResponse.from(usageLogQueryService.rows(
                payer, userId, agentId, from, to, sort, direction, page, size)));
    }
}
