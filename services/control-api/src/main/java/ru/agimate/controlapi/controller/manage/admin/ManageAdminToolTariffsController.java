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
 * The operator's price list for connector tools — the {@code tool_tariffs} table itself. The table is
 * the single source of billing: a listed tool is charged its points per call, an unlisted one is free.
 * Connectors and their tools are read from the regular connector endpoints; this area only edits
 * prices.
 */
@RestController
@RequestMapping(ManageAdminToolTariffsController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: tool tariffs",
        description = "Points per call of connector tools; a tool without a row is free (ADMIN)")
public class ManageAdminToolTariffsController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/tools/tariffs";

    private final ToolTariffService toolTariffService;

    @Operation(summary = "List the price rows", description = "?connectorCode= narrows to one connector")
    @GetMapping("/")
    public SuccessResponse<List<ToolTariffResponse>> list(
            @RequestParam(required = false) String connectorCode
    ) {
        return SuccessResponse.ok(toolTariffService.list(connectorCode));
    }

    @Operation(summary = "Set the price of one tool call",
            description = "An upsert; the price becomes hand-entered and the shipped price file no "
                    + "longer overwrites it. 404 for a tool the build does not register")
    @PutMapping("/{connectorCode}/{toolName}")
    public SuccessResponse<ToolTariffResponse> update(
            @PathVariable String connectorCode,
            @PathVariable String toolName,
            @Valid @RequestBody UpdateToolTariffRequest request
    ) {
        return SuccessResponse.ok(
                toolTariffService.upsert(connectorCode, toolName, request.pointsPerCall()));
    }

    @Operation(summary = "Remove a tool's price", description = "The tool becomes free")
    @DeleteMapping("/{connectorCode}/{toolName}")
    public SuccessResponse<Void> delete(
            @PathVariable String connectorCode,
            @PathVariable String toolName
    ) {
        toolTariffService.delete(connectorCode, toolName);
        return SuccessResponse.empty();
    }
}
