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
import ru.agimate.controlapi.controller.manage.dto.usage.ModelPriceProviderResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.ModelPriceResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateModelPriceRequest;
import ru.agimate.controlapi.service.usage.ModelPriceService;

import java.util.List;
import java.util.UUID;

/**
 * The operator's price sheet for models. Every row shows the effective price of each field and where
 * it came from; a hand-entered price beats discovery until it is reset back to it.
 */
@RestController
@RequestMapping(ManageAdminModelPriceController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: LLM model prices",
        description = "Effective model prices with their sources, and the hand-entered override (ADMIN)")
public class ManageAdminModelPriceController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/llm-model-prices";

    private final ModelPriceService modelPriceService;

    @Operation(summary = "List the platform providers whose models can be priced",
            description = "The provider picker of the admin screen; user-owned (BYOK) providers are "
                    + "out of scope")
    @GetMapping("/providers/")
    public SuccessResponse<List<ModelPriceProviderResponse>> providers() {
        return SuccessResponse.ok(modelPriceService.providers());
    }

    @Operation(summary = "List model prices with each field's source",
            description = "?providerId= narrows to one provider's models, ?search= matches the model id "
                    + "case-insensitively; both optional, paged")
    @GetMapping("/")
    public SuccessResponse<PageResponse<ModelPriceResponse>> list(
            @RequestParam(required = false) UUID providerId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Page<ModelPriceResponse> result = modelPriceService.list(providerId, search,
                PageRequests.of(page, size, Sort.by("model").ascending()));
        return SuccessResponse.ok(PageResponse.from(result));
    }

    @Operation(summary = "Replace a model's hand-entered prices",
            description = "A null field inherits (the effective value falls through to the curated "
                    + "defaults or the configured rates); 0 makes the class free. At least one field "
                    + "is required — reset restores the provider's own prices")
    @PutMapping("/{modelRowId}")
    public SuccessResponse<ModelPriceResponse> update(
            @PathVariable UUID modelRowId,
            @Valid @RequestBody UpdateModelPriceRequest request
    ) {
        return SuccessResponse.ok(modelPriceService.update(modelRowId, request));
    }

    @Operation(summary = "Reset a model's prices to the provider's own",
            description = "Re-reads the prices the provider reported in its stored listing; fields it "
                    + "never priced fall back to the curated defaults")
    @DeleteMapping("/{modelRowId}")
    public SuccessResponse<ModelPriceResponse> reset(@PathVariable UUID modelRowId) {
        return SuccessResponse.ok(modelPriceService.reset(modelRowId));
    }
}
