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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.ToolTariffResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateToolTariffRequest;
import ru.agimate.controlapi.service.usage.ToolTariffService;

import java.util.List;

/**
 * The operator's price sheet for connector tools. Only a {@code BILLABLE} tool is priced here: a
 * {@code FREE} tool is never charged, and an {@code LLM} tool is charged through the model path.
 */
@RestController
@RequestMapping(ManageAdminToolTariffController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: tool tariffs",
        description = "Points per call of the connector tools that the platform pays for (ADMIN)")
public class ManageAdminToolTariffController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/tool-tariffs";

    private final ToolTariffService toolTariffService;

    @Operation(summary = "List registered tools with their usage mode and tariff",
            description = "?connectorCode= narrows to one connector; a row whose tool is no longer "
                    + "registered comes back with a null usageMode")
    @GetMapping("/")
    public SuccessResponse<List<ToolTariffResponse>> list(
            @RequestParam(required = false) String connectorCode
    ) {
        return SuccessResponse.ok(toolTariffService.list(connectorCode));
    }

    @Operation(summary = "Set the price of one tool call",
            description = "An upsert; the price becomes hand-entered and the shipped tariff file no "
                    + "longer overwrites it. 400 for a tool that is not billable")
    @PutMapping("/{connectorCode}/{toolName}")
    public SuccessResponse<ToolTariffResponse> update(
            @PathVariable String connectorCode,
            @PathVariable String toolName,
            @Valid @RequestBody UpdateToolTariffRequest request
    ) {
        return SuccessResponse.ok(
                toolTariffService.upsert(connectorCode, toolName, request.pointsPerCall()));
    }

    @Operation(summary = "Remove the tariff row of a tool",
            description = "409 for a billable tool — a missing row fails the startup guard and the "
                    + "tool would be silently free; set the price to 0 instead")
    @DeleteMapping("/{connectorCode}/{toolName}")
    public SuccessResponse<Void> delete(
            @PathVariable String connectorCode,
            @PathVariable String toolName
    ) {
        toolTariffService.delete(connectorCode, toolName);
        return SuccessResponse.empty();
    }
}
