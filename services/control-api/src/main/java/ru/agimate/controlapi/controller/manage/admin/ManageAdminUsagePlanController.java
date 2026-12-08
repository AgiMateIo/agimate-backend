package ru.agimate.controlapi.controller.manage.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanOverviewResponse;
import ru.agimate.controlapi.service.usage.plan.UsagePlanViewService;

import java.util.UUID;

@RestController
@RequestMapping(ManageAdminUsagePlanController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: usage plan", description = "Plan overview of an arbitrary user (admins only)")
public class ManageAdminUsagePlanController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/usage-plan";

    private final UsagePlanViewService usagePlanViewService;

    @Operation(summary = "Plan overview of a given user",
            description = "The same shape as /manage/usage-plan/, but for the user in the path")
    @GetMapping("/{userId}/")
    public SuccessResponse<UsagePlanOverviewResponse> overview(@PathVariable UUID userId) {
        return SuccessResponse.ok(usagePlanViewService.overview(userId));
    }
}
