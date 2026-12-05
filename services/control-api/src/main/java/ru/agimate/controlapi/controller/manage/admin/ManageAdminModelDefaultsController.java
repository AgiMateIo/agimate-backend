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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.PageRequests;
import ru.agimate.common.rest.PageResponse;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.CreateModelDefaultRequest;
import ru.agimate.controlapi.controller.manage.dto.llm.ModelDefaultResponse;
import ru.agimate.controlapi.controller.manage.dto.llm.UpdateModelDefaultRequest;
import ru.agimate.controlapi.service.llm.defaults.ModelDefaultsService;

import java.util.UUID;

/**
 * The curated model fallback, editable by hand: the row a provider's registry is filled from when
 * discovery reports nothing. An edited row is marked manual and the shipped snapshot skips it until
 * it is reset.
 */
@RestController
@RequestMapping(ManageAdminModelDefaultsController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: model fallback",
        description = "The curated capability and price fallback for models whose provider reports "
                + "nothing (ADMIN)")
public class ManageAdminModelDefaultsController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/llm-model-defaults";

    private final ModelDefaultsService modelDefaultsService;

    @Operation(summary = "List the curated fallback",
            description = "?search= matches the model id case-insensitively; paged. `seeded` marks "
                    + "a model the shipped snapshot knows, `manual` a row edited by hand")
    @GetMapping("/")
    public SuccessResponse<PageResponse<ModelDefaultResponse>> list(
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        Page<ModelDefaultResponse> result = modelDefaultsService.list(search,
                PageRequests.of(page, size, Sort.by("model").ascending()));
        return SuccessResponse.ok(PageResponse.from(result));
    }

    @Operation(summary = "Add a row for a model the snapshot does not ship",
            description = "409 when the model already has a row; the new row is manual from the start")
    @PostMapping("/")
    public SuccessResponse<ModelDefaultResponse> create(
            @Valid @RequestBody CreateModelDefaultRequest request
    ) {
        return SuccessResponse.ok(modelDefaultsService.create(request));
    }

    @Operation(summary = "Replace a row's fields",
            description = "The model id is immutable. The row becomes manual, so the shipped "
                    + "snapshot stops touching it until a reset")
    @PutMapping("/{rowId}")
    public SuccessResponse<ModelDefaultResponse> update(
            @PathVariable UUID rowId,
            @Valid @RequestBody UpdateModelDefaultRequest request
    ) {
        return SuccessResponse.ok(modelDefaultsService.update(rowId, request));
    }

    @Operation(summary = "Reset a row to the shipped snapshot",
            description = "Restores capabilities and prices from the snapshot and drops the manual "
                    + "flag; 404 when the snapshot does not ship the model")
    @PostMapping("/{rowId}/reset")
    public SuccessResponse<ModelDefaultResponse> reset(@PathVariable UUID rowId) {
        return SuccessResponse.ok(modelDefaultsService.reset(rowId));
    }

    @Operation(summary = "Delete a row",
            description = "A model the snapshot ships will be re-created on the next start; a "
                    + "hand-added row is gone for good")
    @DeleteMapping("/{rowId}")
    public SuccessResponse<Void> delete(@PathVariable UUID rowId) {
        modelDefaultsService.delete(rowId);
        return SuccessResponse.empty();
    }
}
