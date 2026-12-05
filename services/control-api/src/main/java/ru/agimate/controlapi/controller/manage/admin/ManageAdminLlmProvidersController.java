package ru.agimate.controlapi.controller.manage.admin;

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
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.llm.CreatePlatformLlmProviderRequest;
import ru.agimate.controlapi.controller.manage.dto.llm.LlmProviderCatalogResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.LlmProviderResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.RefreshModelsResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.UpdateLlmProviderRequest;
import ru.agimate.controlapi.service.LlmProviderService;
import ru.agimate.controlapi.service.llm.catalog.LlmProviderCatalogService;

import java.util.List;
import java.util.UUID;

/**
 * Platform providers — the wallets the operator pays from. The delegate is the same
 * {@link LlmProviderService} the user-facing endpoints use, but every write first requires the row
 * to belong to the platform: the admin flag alone would also open the admin's own BYOK rows.
 */
@RestController
@RequestMapping(ManageAdminLlmProvidersController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: platform LLM providers",
        description = "The platform's own LLM providers and their model registries (ADMIN)")
public class ManageAdminLlmProvidersController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/llm/providers";

    private final LlmProviderService llmProviderService;
    private final LlmProviderCatalogService llmProviderCatalogService;

    @Operation(summary = "List the platform's providers")
    @GetMapping("/")
    public SuccessResponse<List<LlmProviderResponse>> list() {
        return SuccessResponse.ok(llmProviderService.listPlatformProviders());
    }

    @Operation(summary = "Catalogue of known providers to prefill the create form")
    @GetMapping("/catalog/")
    public SuccessResponse<List<LlmProviderCatalogResponse>> catalog() {
        return SuccessResponse.ok(llmProviderCatalogService.list());
    }

    @Operation(summary = "Add a platform provider",
            description = "The name is unique among platform providers; the row is created disabled")
    @PostMapping("/")
    public SuccessResponse<LlmProviderResponse> create(
            @Valid @RequestBody CreatePlatformLlmProviderRequest request
    ) {
        return SuccessResponse.ok(llmProviderService.createPlatformProvider(request));
    }

    @Operation(summary = "Get a platform provider")
    @GetMapping("/{id}")
    public SuccessResponse<LlmProviderResponse> get(@PathVariable UUID id) {
        return SuccessResponse.ok(LlmProviderResponse.from(llmProviderService.requirePlatform(id)));
    }

    @Operation(summary = "Update a platform provider (partial)")
    @PatchMapping("/{id}")
    public SuccessResponse<LlmProviderResponse> update(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody UpdateLlmProviderRequest request
    ) {
        llmProviderService.requirePlatform(id);
        return SuccessResponse.ok(
                llmProviderService.update(id, UUID.fromString(principal.id()), true, request));
    }

    @Operation(summary = "Delete a platform provider",
            description = "Refused while the provider still serves a platform purpose")
    @DeleteMapping("/{id}")
    public SuccessResponse<Void> delete(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @PathVariable UUID id
    ) {
        llmProviderService.requirePlatform(id);
        llmProviderService.delete(id, UUID.fromString(principal.id()), true);
        return SuccessResponse.empty();
    }

    @Operation(summary = "Refresh the provider's model registry from its listing")
    @PostMapping("/{id}/refresh-models")
    public SuccessResponse<RefreshModelsResponse> refreshModels(
            @AuthenticationPrincipal AgimateUserPrincipal principal,
            @PathVariable UUID id
    ) {
        llmProviderService.requirePlatform(id);
        return SuccessResponse.ok(
                llmProviderService.refreshModels(id, UUID.fromString(principal.id()), true));
    }
}
