package ru.agimate.controlapi.controller.manage.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.usage.reset.CreateUsageResetRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.reset.UsageResetResponse;
import ru.agimate.controlapi.database.enums.ResetReason;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.usage.UsageResetService;
import ru.agimate.controlapi.service.usage.UsageResetService.PurchaseResult;
import ru.agimate.controlapi.service.usage.UsageWindowService;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Issues a usage reset. A {@code PURCHASE} is idempotent by {@code externalRef} and only applies to
 * the exhausted five-hour window; {@code SUPPORT} and {@code ADMIN} reset the named window without
 * a precondition. {@code UPGRADE} is issued by the plan assignment, never over the API.
 */
@RestController
@RequestMapping(ManageAdminUsageResetController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: usage resets", description = "Purchase, support and administrator resets (ADMIN)")
public class ManageAdminUsageResetController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/usage-resets";

    private final UsageResetService usageResetService;
    private final UsageWindowService windowService;
    private final Clock clock;

    @Operation(summary = "Issue a usage reset",
            description = "PURCHASE requires the five-hour window and a non-blank externalRef and "
                    + "is idempotent by it; 409 when the five-hour window is not exhausted or the "
                    + "week is. SUPPORT and ADMIN require a window and reject an externalRef")
    @PostMapping("/")
    public SuccessResponse<UsageResetResponse> reset(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @Valid @RequestBody CreateUsageResetRequest request
    ) {
        if (request.reason() == ResetReason.UPGRADE) {
            throw new BadRequestStatusException(
                    "UPGRADE is issued by a plan assignment, not over the API");
        }
        if (request.reason() == ResetReason.PURCHASE) {
            return SuccessResponse.ok(purchase(request));
        }
        return SuccessResponse.ok(grant(principal, request));
    }

    private UsageResetResponse purchase(CreateUsageResetRequest request) {
        if (request.window() != UsageWindowKind.FIVE_HOURS) {
            throw new BadRequestStatusException("A purchase resets only the five-hour window");
        }
        if (request.externalRef() == null || request.externalRef().isBlank()) {
            throw new BadRequestStatusException("A purchase requires an external reference");
        }
        PurchaseResult result = usageResetService.purchase(request.userId(), request.externalRef());
        return new UsageResetResponse(result.applied(), UsageWindowKind.FIVE_HOURS,
                result.resetsAt());
    }

    private UsageResetResponse grant(AgimateUserPrincipal principal,
                                     CreateUsageResetRequest request) {
        if (request.externalRef() != null) {
            throw new BadRequestStatusException(
                    "An external reference is only valid for a purchase");
        }
        UUID actorId = UUID.fromString(principal.id());
        boolean applied = usageResetService.grant(request.userId(), request.window(),
                request.reason(), actorId);
        LocalDateTime now = LocalDateTime.now(clock);
        return new UsageResetResponse(applied, request.window(),
                windowService.states(request.userId(), now).get(request.window()).resetsAt());
    }
}
