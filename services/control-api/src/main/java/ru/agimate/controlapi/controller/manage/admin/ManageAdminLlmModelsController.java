package ru.agimate.controlapi.controller.manage.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.PageRequests;
import ru.agimate.common.rest.PageResponse;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.ModelPriceResponse;
import ru.agimate.controlapi.service.usage.ModelPriceService;

import java.util.UUID;

/**
 * The cross-provider model search — the price sheet's reading view. Writes are addressed through
 * the owning provider ({@link ManageAdminProviderModelsController}), so a row can never be edited
 * under a provider that does not own it.
 */
@RestController
@RequestMapping(ManageAdminLlmModelsController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: LLM models",
        description = "Model prices across the platform's providers, each field with its source (ADMIN)")
public class ManageAdminLlmModelsController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/llm/models";

    private final ModelPriceService modelPriceService;

    @Operation(summary = "List model prices with each field's source",
            description = "?providerId= narrows to one platform provider, ?search= matches the model "
                    + "id case-insensitively; both optional, paged")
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
}
