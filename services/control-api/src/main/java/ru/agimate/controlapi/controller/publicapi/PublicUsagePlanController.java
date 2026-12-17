package ru.agimate.controlapi.controller.publicapi;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.publicapi.dto.PublicUsagePlanResponse;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService;

import java.time.Duration;
import java.util.List;

/**
 * The tariff plans shown to anonymous visitors on the pricing page. Limits and caps only; prices
 * and marketing copy live on the frontend.
 */
@RestController
@RequestMapping(PublicUsagePlanController.PATH)
@RequiredArgsConstructor
@Tag(name = "Public plans", description = "Tariff plans without authentication")
public class PublicUsagePlanController {

    public static final String PATH = "/public/plans";

    private static final CacheControl CACHE = CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic();

    private final UsagePlanService usagePlanService;

    @Operation(summary = "Paid tariff plans")
    @GetMapping("/")
    public ResponseEntity<SuccessResponse<List<PublicUsagePlanResponse>>> list() {
        List<PublicUsagePlanResponse> plans = usagePlanService.listWithoutAssignments().stream()
                .filter(view -> !view.plan().isSystem() && view.plan().isEnabled())
                .map(PublicUsagePlanResponse::from)
                .toList();
        return ResponseEntity.ok().cacheControl(CACHE).body(SuccessResponse.ok(plans));
    }
}
