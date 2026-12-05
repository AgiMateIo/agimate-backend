package ru.agimate.controlapi.controller.manage;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.usage.CreateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageQuotaResponse;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.LlmProviderService;
import ru.agimate.controlapi.service.usage.QuotaScope;
import ru.agimate.controlapi.service.usage.QuotaScope.LlmScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ProviderScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ToolScope;
import ru.agimate.controlapi.service.usage.UsageQuotaService;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The canonical quota API: a limit on points or tokens per sliding window, scoped either to a
 * provider (the wallet, or a platform provider for an admin) or to a resource (a model purpose, a
 * connector tool). Ownership gates a provider quota; a resource quota is a platform-wide decision, so
 * only an admin sees or changes it. Enforcement is not here — see {@code UsageQuotaEnforcer}.
 */
@RestController
@RequestMapping(ManageUsageQuotaController.PATH)
@RequiredArgsConstructor
@Tag(name = "Usage Quotas", description = "Sliding-window quotas on points or tokens, per provider or resource")
public class ManageUsageQuotaController {

    public static final String PATH = "/manage/usage-quotas";

    private final UsageQuotaService usageQuotaService;
    private final LlmProviderService llmProviderService;

    @Operation(summary = "List quotas",
            description = "?providerId= — that provider's quotas (owner or platform admin); "
                    + "?resource=LLM&modelPurpose= or ?resource=TOOL&connectorCode=&toolName= — the "
                    + "resource's quotas (admin); neither — the caller's own provider quotas plus, for "
                    + "an admin, the platform providers and every resource quota")
    @GetMapping("/")
    public SuccessResponse<List<UsageQuotaResponse>> list(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @RequestParam(required = false) UUID providerId,
            @RequestParam(required = false) UsageResource resource,
            @RequestParam(required = false) LlmPurpose modelPurpose,
            @RequestParam(required = false) String connectorCode,
            @RequestParam(required = false) String toolName
    ) {
        UUID userId = UUID.fromString(principal.id());
        if (providerId == null && resource == null && modelPurpose == null
                && connectorCode == null && toolName == null) {
            return SuccessResponse.ok(listAll(userId, principal.isAdmin()));
        }
        QuotaScope scope = usageQuotaService.scopeOf(providerId, resource, modelPurpose,
                connectorCode, toolName);
        authorize(principal, scope);
        return SuccessResponse.ok(usageQuotaService.list(scope).stream()
                .map(UsageQuotaResponse::from)
                .toList());
    }

    @Operation(summary = "Create a quota", description = "409 when a quota for the same scope, window and metric exists")
    @PostMapping("/")
    public SuccessResponse<UsageQuotaResponse> create(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @Valid @RequestBody CreateUsageQuotaRequest request
    ) {
        QuotaScope scope = usageQuotaService.scopeOf(request.providerId(), request.resource(),
                request.modelPurpose(), request.connectorCode(), request.toolName());
        authorize(principal, scope);
        return SuccessResponse.ok(UsageQuotaResponse.from(usageQuotaService.create(
                scope, request.window(), request.metric(), request.limitAmount())));
    }

    @Operation(summary = "Update a quota's limit")
    @PatchMapping("/{quotaId}")
    public SuccessResponse<UsageQuotaResponse> update(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @PathVariable UUID quotaId,
            @Valid @RequestBody UpdateUsageQuotaRequest request
    ) {
        authorize(principal, usageQuotaService.scopeOf(usageQuotaService.quota(quotaId)));
        return SuccessResponse.ok(UsageQuotaResponse.from(
                usageQuotaService.updateLimit(quotaId, request.limitAmount())));
    }

    @Operation(summary = "Delete a quota")
    @DeleteMapping("/{quotaId}")
    public SuccessResponse<Void> delete(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @PathVariable UUID quotaId
    ) {
        authorize(principal, usageQuotaService.scopeOf(usageQuotaService.quota(quotaId)));
        usageQuotaService.delete(quotaId);
        return SuccessResponse.empty();
    }

    private List<UsageQuotaResponse> listAll(UUID userId, boolean admin) {
        List<UsageQuotaResponse> result = new ArrayList<>();
        for (var provider : llmProviderService.listForUser(userId, admin)) {
            usageQuotaService.list(new ProviderScope(provider.id())).stream()
                    .map(UsageQuotaResponse::from)
                    .forEach(result::add);
        }
        if (admin) {
            usageQuotaService.listResourceQuotas().stream()
                    .map(UsageQuotaResponse::from)
                    .forEach(result::add);
        }
        return result;
    }

    /** A provider quota belongs to the provider's owner (or a platform admin); a resource quota is admin-only. */
    private void authorize(AgimateUserPrincipal principal, QuotaScope scope) {
        switch (scope) {
            case ProviderScope s -> llmProviderService.requireOwnedOrPlatformAdmin(
                    s.providerId(), UUID.fromString(principal.id()), principal.isAdmin());
            case LlmScope ignored -> requireAdmin(principal);
            case ToolScope ignored -> requireAdmin(principal);
        }
    }

    private static void requireAdmin(AgimateUserPrincipal principal) {
        if (!principal.isAdmin()) {
            throw new ForbiddenStatusException("Access denied");
        }
    }
}
