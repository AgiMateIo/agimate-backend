package ru.agimate.controlapi.controller.manage.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.ReplacePurposeQuotasRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageQuotaResponse;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.service.usage.QuotaScope.LlmScope;
import ru.agimate.controlapi.service.usage.UsageQuotaService;

import java.util.List;

/**
 * Sliding-window limits of one model purpose — the same rows the generic quota API manages, nested
 * under the purpose they belong to. The whole set is replaced at once: the admin form edits every
 * window on one screen.
 */
@RestController
@RequestMapping(ManageAdminPurposeQuotaController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: purpose quotas",
        description = "Limits on a platform model purpose in points or tokens (ADMIN)")
public class ManageAdminPurposeQuotaController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/llm/purposes/{purpose}/quotas";

    private final UsageQuotaService usageQuotaService;

    @Operation(summary = "List the purpose's quotas")
    @GetMapping("/")
    public SuccessResponse<List<UsageQuotaResponse>> list(@PathVariable LlmPurpose purpose) {
        return SuccessResponse.ok(rows(purpose));
    }

    @Operation(summary = "Replace the purpose's quota set",
            description = "Rows missing from the list are removed; a duplicate window and metric "
                    + "is a 400")
    @PutMapping("/")
    public SuccessResponse<List<UsageQuotaResponse>> replace(
            @PathVariable LlmPurpose purpose,
            @Valid @RequestBody ReplacePurposeQuotasRequest request
    ) {
        List<UsageQuotaService.QuotaSpec> specs = request.quotas().stream()
                .map(quota -> new UsageQuotaService.QuotaSpec(
                        quota.window(), quota.metric(), quota.limitAmount()))
                .toList();
        return SuccessResponse.ok(usageQuotaService.replace(new LlmScope(purpose), specs).stream()
                .map(UsageQuotaResponse::from)
                .toList());
    }

    @Operation(summary = "Remove every quota of the purpose")
    @DeleteMapping("/")
    public SuccessResponse<Void> deleteAll(@PathVariable LlmPurpose purpose) {
        usageQuotaService.deleteAll(new LlmScope(purpose));
        return SuccessResponse.empty();
    }

    private List<UsageQuotaResponse> rows(LlmPurpose purpose) {
        return usageQuotaService.list(new LlmScope(purpose)).stream()
                .map(UsageQuotaResponse::from)
                .toList();
    }
}
