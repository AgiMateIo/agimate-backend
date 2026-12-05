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
import ru.agimate.controlapi.controller.manage.dto.usage.ToolCatalogueResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.ToolPointsResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateToolPointsRequest;
import ru.agimate.controlapi.service.usage.ToolTariffService;

import java.util.List;

/**
 * The operator's price list for connector tools. The catalogue is the picker — every registered
 * connector and its tools with the current price; the {@code tool_tariffs} table is the single source
 * of billing: a listed tool is charged its points per call, an unlisted one is free.
 */
@RestController
@RequestMapping(ManageAdminToolPointsController.PATH)
@RequiredArgsConstructor
@Tag(name = "Admin: tool points",
        description = "Connector tools and the points one call costs; a tool without a row is free (ADMIN)")
public class ManageAdminToolPointsController {

    public static final String PATH = ManageAdminPaths.PREFIX + "/tools";

    private final ToolTariffService toolTariffService;

    @Operation(summary = "List connectors and their tools with the current price",
            description = "The picker's data: connector, its static tools, the price row of each "
                    + "(null — free). Dynamic connectors with no static tools are absent")
    @GetMapping("/")
    public SuccessResponse<List<ToolCatalogueResponse>> catalogue() {
        return SuccessResponse.ok(toolTariffService.catalogue());
    }

    @Operation(summary = "List the price rows", description = "?connectorCode= narrows to one connector")
    @GetMapping("/points/")
    public SuccessResponse<List<ToolPointsResponse>> list(
            @RequestParam(required = false) String connectorCode
    ) {
        return SuccessResponse.ok(toolTariffService.list(connectorCode));
    }

    @Operation(summary = "Set the price of one tool call",
            description = "An upsert; the price becomes hand-entered and the shipped price file no "
                    + "longer overwrites it. 404 for a tool the build does not register")
    @PutMapping("/points/{connectorCode}/{toolName}")
    public SuccessResponse<ToolPointsResponse> update(
            @PathVariable String connectorCode,
            @PathVariable String toolName,
            @Valid @RequestBody UpdateToolPointsRequest request
    ) {
        return SuccessResponse.ok(
                toolTariffService.upsert(connectorCode, toolName, request.pointsPerCall()));
    }

    @Operation(summary = "Remove a tool's price", description = "The tool becomes free")
    @DeleteMapping("/points/{connectorCode}/{toolName}")
    public SuccessResponse<Void> delete(
            @PathVariable String connectorCode,
            @PathVariable String toolName
    ) {
        toolTariffService.delete(connectorCode, toolName);
        return SuccessResponse.empty();
    }
}
