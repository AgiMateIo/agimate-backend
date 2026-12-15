package ru.agimate.controlapi.controller.manage;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.GiftUsagePlanRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanOverviewResponse;
import ru.agimate.controlapi.service.usage.plan.PlanGiftService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanViewService;

import java.util.UUID;

@RestController
@RequestMapping(ManageUsagePlanController.PATH)
@RequiredArgsConstructor
@Tag(name = "Usage plan", description = "Own tariff plan overview: limits, spend and caps")
public class ManageUsagePlanController {

    public static final String PATH = "/manage/usage-plan";

    private final UsagePlanViewService usagePlanViewService;
    private final PlanGiftService planGiftService;

    @Operation(summary = "Own plan overview",
            description = "Both anchored windows with the limit, the platform spend, the remaining "
                    + "points and the breakdown by model purpose, by tool and by resource-group caps")
    @GetMapping("/")
    public SuccessResponse<UsagePlanOverviewResponse> overview(
            @AuthenticationPrincipal AgimateUserPrincipal principal
    ) {
        return SuccessResponse.ok(usagePlanViewService.overview(
                UUID.fromString(principal.id())));
    }

    @Operation(summary = "Receive the chosen plan as a 30-day gift")
    @PostMapping("/gift")
    public SuccessResponse<UsagePlanOverviewResponse> gift(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @Valid @RequestBody GiftUsagePlanRequest request
    ) {
        UUID userId = UUID.fromString(principal.id());
        planGiftService.grant(userId, request.planId());
        return SuccessResponse.ok(usagePlanViewService.overview(userId));
    }
}
