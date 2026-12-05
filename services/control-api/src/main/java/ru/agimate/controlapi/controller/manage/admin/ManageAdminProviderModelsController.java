package ru.agimate.controlapi.controller.manage.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.PageRequests;
import ru.agimate.common.rest.PageResponse;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.ModelPriceResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateModelPriceRequest;
import ru.agimate.controlapi.service.usage.ModelPriceService;

import java.util.UUID;

/**
 * The model registry of one platform provider, with the hand-entered price of each model. The
 * provider in the path must own the model row — anything else is a 404, not a silent cross-provider
 * edit.
 */
@RestController
@RequestMapping(ManageAdminProviderModelsController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: provider models",
        description = "Model prices of one platform provider (ADMIN)")
public class ManageAdminProviderModelsController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/llm/providers/{providerId}/models";

    /** The model picker reads the whole provider listing, so this list allows larger pages. */
    private static final int MAX_PAGE_SIZE = 500;

    private final ModelPriceService modelPriceService;

    @Operation(summary = "List the provider's models with prices and each field's source")
    @GetMapping("/")
    public SuccessResponse<PageResponse<ModelPriceResponse>> list(
            @PathVariable UUID providerId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Page<ModelPriceResponse> result = modelPriceService.list(providerId, search,
                PageRequests.of(page, size, Sort.by("model").ascending(), MAX_PAGE_SIZE));
        return SuccessResponse.ok(PageResponse.from(result));
    }

    @Operation(summary = "Replace a model's hand-entered prices",
            description = "A null field inherits (the effective value falls through to the curated "
                    + "defaults or the configured rates); 0 makes the class free. At least one field "
                    + "is required — reset restores the provider's own prices")
    @PutMapping("/{modelRowId}")
    public SuccessResponse<ModelPriceResponse> update(
            @PathVariable UUID providerId,
            @PathVariable UUID modelRowId,
            @Valid @RequestBody UpdateModelPriceRequest request
    ) {
        return SuccessResponse.ok(modelPriceService.update(providerId, modelRowId, request));
    }

    @Operation(summary = "Reset a model's prices to the provider's own",
            description = "Re-reads the prices the provider reported in its stored listing; fields it "
                    + "never priced fall back to the curated defaults")
    @DeleteMapping("/{modelRowId}")
    public SuccessResponse<ModelPriceResponse> reset(
            @PathVariable UUID providerId,
            @PathVariable UUID modelRowId
    ) {
        return SuccessResponse.ok(modelPriceService.reset(providerId, modelRowId));
    }
}
