package ru.agimate.controlapi.controller.manage.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.AssignUsagePlanRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.CreateUsagePlanRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.PlanCapRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UpdateUsagePlanRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanAnalyticsListResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanPressureResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanResponse;
import ru.agimate.controlapi.service.usage.plan.UsagePlanAnalyticsService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanAssignmentService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanPressureService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanCapSpec;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanCreate;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanUpdate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Tariff plans and their assignments. A plan is edited as a whole set — both window limits and the
 * caps of its slices — so the admin never carries limit ids. The path is the gate:
 * {@code /manage/admin} requires {@code ROLE_ADMIN}. A user without an assignment is on the system
 * {@code free} plan, so unassigning is the way back to it.
 */
@RestController
@RequestMapping(ManageAdminUsagePlansController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: usage plans",
        description = "Tariff plans with window limits, caps and user assignments (ADMIN)")
public class ManageAdminUsagePlansController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/usage-plans";

    private final UsagePlanService usagePlanService;
    private final UsagePlanAssignmentService planAssignmentService;
    private final UsagePlanAnalyticsService analyticsService;
    private final UsagePlanPressureService pressureService;

    @Operation(summary = "List plans",
            description = "Every plan with both window limits, its caps and the number of explicit "
                    + "assignments; users on free are not counted")
    @GetMapping("/")
    public SuccessResponse<List<UsagePlanResponse>> list() {
        return SuccessResponse.ok(usagePlanService.list().stream()
                .map(UsagePlanResponse::from)
                .toList());
    }

    @Operation(summary = "Create a plan",
            description = "409 when the code is already taken; 400 when a cap is malformed, "
                    + "duplicates another cap, exceeds its window limit, or inactivityDays is not "
                    + "positive")
    @PostMapping("/")
    public SuccessResponse<UsagePlanResponse> create(
            @Valid @RequestBody CreateUsagePlanRequest request
    ) {
        return SuccessResponse.ok(UsagePlanResponse.from(usagePlanService.create(
                new PlanCreate(request.code(), request.name(),
                        request.limits().toPlanLimits(), caps(request.caps()),
                        request.inactivityDays()))));
    }

    @Operation(summary = "Update a plan",
            description = "Replaces the name, both window limits, the whole cap set and the "
                    + "inactivity threshold; enabled toggles availability (null keeps it); the code "
                    + "and system flag do not change")
    @PatchMapping("/{planId}")
    public SuccessResponse<UsagePlanResponse> update(
            @PathVariable UUID planId,
            @Valid @RequestBody UpdateUsagePlanRequest request
    ) {
        return SuccessResponse.ok(UsagePlanResponse.from(usagePlanService.update(planId,
                new PlanUpdate(request.name(), request.limits().toPlanLimits(),
                        caps(request.caps()), request.inactivityDays(), request.enabled()))));
    }

    @Operation(summary = "Delete a plan",
            description = "400 for a system plan; 409 when the plan is assigned to users")
    @DeleteMapping("/{planId}")
    public SuccessResponse<Void> delete(@PathVariable UUID planId) {
        usagePlanService.delete(planId);
        return SuccessResponse.empty();
    }

    @Operation(summary = "Assign a plan to a user",
            description = "Replaces the user's current assignment; the actor is taken from the token")
    @PutMapping("/assignments/{userId}")
    public SuccessResponse<Void> assign(
            @PathVariable UUID userId,
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @Valid @RequestBody AssignUsagePlanRequest request
    ) {
        planAssignmentService.assign(userId, request.planId(), UUID.fromString(principal.id()));
        return SuccessResponse.empty();
    }

    @Operation(summary = "Unassign a plan from a user",
            description = "The user returns to the system free plan")
    @DeleteMapping("/assignments/{userId}")
    public SuccessResponse<Void> unassign(
            @PathVariable UUID userId,
            @AuthenticationPrincipal AgimateUserPrincipal principal
    ) {
        usagePlanService.unassign(userId, UUID.fromString(principal.id()));
        return SuccessResponse.empty();
    }

    @Operation(summary = "Usage analytics of every plan",
            description = "Plan spend, active users, the per-user distribution and the breakdown "
                    + "by purpose and tool over a half-open UTC period; from defaults to 30 days "
                    + "before to, to defaults to now; from >= to and a period over 366 days are 400")
    @GetMapping("/analytics/")
    public SuccessResponse<UsagePlanAnalyticsListResponse> analytics(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime to
    ) {
        return SuccessResponse.ok(analyticsService.analytics(from, to));
    }

    @Operation(summary = "Limit pressure of a plan",
            description = "Each active user's sliding peak spend over 5 hours and 7 days, compared "
                    + "with the plan's current limits; from defaults to 30 days before to and to "
                    + "defaults to now; from >= to and a period over 92 days are 400, an unknown "
                    + "plan is 404")
    @GetMapping("/{planId}/pressure/")
    public SuccessResponse<UsagePlanPressureResponse> pressure(
            @PathVariable UUID planId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            LocalDateTime to
    ) {
        return SuccessResponse.ok(pressureService.pressure(planId, from, to));
    }

    private static List<PlanCapSpec> caps(List<PlanCapRequest> caps) {
        return caps.stream().map(PlanCapRequest::toSpec).toList();
    }
}
