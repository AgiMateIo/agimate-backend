package ru.agimate.controlapi.controller.manage.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.CreateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageQuotaResponse;
import ru.agimate.controlapi.service.LlmProviderService;
import ru.agimate.controlapi.service.usage.UsageQuotaService;

import java.util.List;
import java.util.UUID;

/**
 * The canonical quota API: a limit in points per anchored window on a platform provider's wallet. The
 * path is the gate: {@code /manage/admin} requires {@code ROLE_ADMIN}, so only the administrator
 * reads or sets quotas. A BYOK provider has no quota. Enforcement is not here — see
 * {@code UsageQuotaEnforcer}.
 */
@RestController
@RequestMapping(ManageAdminUsageQuotaController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: usage quotas",
        description = "Anchored-window quota in points, per platform provider (ADMIN)")
public class ManageAdminUsageQuotaController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/usage-quota";

    private final UsageQuotaService usageQuotaService;
    private final LlmProviderService llmProviderService;

    @Operation(summary = "List quotas", description = "?providerId= — a platform provider's quotas")
    @GetMapping("/")
    public SuccessResponse<List<UsageQuotaResponse>> list(@RequestParam UUID providerId) {
        llmProviderService.requirePlatform(providerId);
        return SuccessResponse.ok(usageQuotaService.list(providerId).stream()
                .map(UsageQuotaResponse::from)
                .toList());
    }

    @Operation(summary = "Create a quota",
            description = "409 when a quota for the provider and window exists")
    @PostMapping("/")
    public SuccessResponse<UsageQuotaResponse> create(
            @Valid @RequestBody CreateUsageQuotaRequest request
    ) {
        llmProviderService.requirePlatform(request.providerId());
        return SuccessResponse.ok(UsageQuotaResponse.from(usageQuotaService.create(
                request.providerId(), request.window(), request.limitAmount())));
    }

    @Operation(summary = "Update a quota's limit")
    @PatchMapping("/{quotaId}")
    public SuccessResponse<UsageQuotaResponse> update(
            @PathVariable UUID quotaId,
            @Valid @RequestBody UpdateUsageQuotaRequest request
    ) {
        requirePlatformQuota(quotaId);
        return SuccessResponse.ok(UsageQuotaResponse.from(
                usageQuotaService.updateLimit(quotaId, request.limitAmount())));
    }

    @Operation(summary = "Delete a quota")
    @DeleteMapping("/{quotaId}")
    public SuccessResponse<Void> delete(@PathVariable UUID quotaId) {
        requirePlatformQuota(quotaId);
        usageQuotaService.delete(quotaId);
        return SuccessResponse.empty();
    }

    /** A quota row exists only on a platform provider — the authorization step of update and delete. */
    private void requirePlatformQuota(UUID quotaId) {
        llmProviderService.requirePlatform(usageQuotaService.quota(quotaId).getProviderId());
    }
}
