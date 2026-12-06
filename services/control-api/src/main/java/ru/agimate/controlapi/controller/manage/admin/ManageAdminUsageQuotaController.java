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
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.LlmProviderService;
import ru.agimate.controlapi.service.usage.QuotaScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ProviderScope;
import ru.agimate.controlapi.service.usage.UsageQuotaService;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The canonical quota API: a limit in points per sliding window, scoped either to a platform
 * provider's wallet or to a resource (a model purpose, a connector tool). The path is the gate:
 * {@code /manage/admin} requires {@code ROLE_ADMIN}, so only the administrator reads or sets
 * quotas. A BYOK provider has no quota. Enforcement is not here — see {@code UsageQuotaEnforcer}.
 */
@RestController
@RequestMapping(ManageAdminUsageQuotaController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: usage quotas",
        description = "Sliding-window quota in points, per platform provider or resource (ADMIN)")
public class ManageAdminUsageQuotaController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/usage-quota";

    private final UsageQuotaService usageQuotaService;
    private final LlmProviderService llmProviderService;

    @Operation(summary = "List quotas",
            description = "?providerId= — a platform provider's quotas; "
                    + "?resource=LLM&modelPurpose= or ?resource=TOOL&connectorCode=&toolName= — the "
                    + "resource's quotas; neither — every platform provider and every resource quota")
    @GetMapping("/")
    public SuccessResponse<List<UsageQuotaResponse>> list(
            @RequestParam(required = false) UUID providerId,
            @RequestParam(required = false) UsageResource resource,
            @RequestParam(required = false) LlmPurpose modelPurpose,
            @RequestParam(required = false) String connectorCode,
            @RequestParam(required = false) String toolName
    ) {
        if (providerId == null && resource == null && modelPurpose == null
                && connectorCode == null && toolName == null) {
            return SuccessResponse.ok(listAll());
        }
        QuotaScope scope = usageQuotaService.scopeOf(providerId, resource, modelPurpose,
                connectorCode, toolName);
        authorize(scope);
        return SuccessResponse.ok(usageQuotaService.list(scope).stream()
                .map(UsageQuotaResponse::from)
                .toList());
    }

    @Operation(summary = "Create a quota",
            description = "409 when a quota for the same scope and window exists")
    @PostMapping("/")
    public SuccessResponse<UsageQuotaResponse> create(
            @Valid @RequestBody CreateUsageQuotaRequest request
    ) {
        QuotaScope scope = usageQuotaService.scopeOf(request.providerId(), request.resource(),
                request.modelPurpose(), request.connectorCode(), request.toolName());
        authorize(scope);
        return SuccessResponse.ok(UsageQuotaResponse.from(usageQuotaService.create(
                scope, request.window(), request.limitAmount())));
    }

    @Operation(summary = "Update a quota's limit")
    @PatchMapping("/{quotaId}")
    public SuccessResponse<UsageQuotaResponse> update(
            @PathVariable UUID quotaId,
            @Valid @RequestBody UpdateUsageQuotaRequest request
    ) {
        authorize(usageQuotaService.scopeOf(usageQuotaService.quota(quotaId)));
        return SuccessResponse.ok(UsageQuotaResponse.from(
                usageQuotaService.updateLimit(quotaId, request.limitAmount())));
    }

    @Operation(summary = "Delete a quota")
    @DeleteMapping("/{quotaId}")
    public SuccessResponse<Void> delete(@PathVariable UUID quotaId) {
        authorize(usageQuotaService.scopeOf(usageQuotaService.quota(quotaId)));
        usageQuotaService.delete(quotaId);
        return SuccessResponse.empty();
    }

    private List<UsageQuotaResponse> listAll() {
        List<UsageQuotaResponse> result = new ArrayList<>();
        for (var provider : llmProviderService.listPlatformProviders()) {
            usageQuotaService.list(new ProviderScope(provider.id())).stream()
                    .map(UsageQuotaResponse::from)
                    .forEach(result::add);
        }
        usageQuotaService.listResourceQuotas().stream()
                .map(UsageQuotaResponse::from)
                .forEach(result::add);
        return result;
    }

    /** Provider quotas exist only on platform providers; a resource scope is admin-wide. */
    private void authorize(QuotaScope scope) {
        if (scope instanceof ProviderScope s) {
            llmProviderService.requirePlatform(s.providerId());
        }
    }
}
