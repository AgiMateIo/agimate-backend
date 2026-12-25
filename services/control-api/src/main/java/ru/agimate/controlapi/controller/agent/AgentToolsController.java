package ru.agimate.controlapi.controller.agent;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.controller.agent.dto.AgentToolResponse;
import ru.agimate.controlapi.security.AgentPrincipal;
import ru.agimate.controlapi.service.AgentService;
import ru.agimate.controlapi.service.tool.AgentToolCatalogService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping(AgentToolsController.PATH)
@RequiredArgsConstructor
@Tag(name = "Tool Definitions", description = "Get tool schemas via API Key")
public class AgentToolsController {

    public static final String PATH = AgentController.PATH + "/tools";

    private final AgentToolCatalogService toolCatalogService;
    private final AgentService agentService;

    @Operation(
            summary = "Get available tools",
            description = "Returns the tools of the agent's bound usable connections, one entry per connection, with description and input schema",
            security = @SecurityRequirement(name = "ApiKey")
    )
    @GetMapping("/")
    public SuccessResponse<List<AgentToolResponse>> getAvailableTools(
            @AuthenticationPrincipal AgentPrincipal principal) {
        return SuccessResponse.ok(agentService.getAvailableTools(principal.agentId()));
    }

    @Operation(
            summary = "Get available tools for a connector",
            description = "Returns tool definitions of the given connector for the authenticated agent: only bound, "
                    + "enabled and authorized connections, minus what ABAC denies and what the connector "
                    + "requirement hides. Dynamic connectors need a connectionId; a static connector without "
                    + "one resolves its single bound connection.",
            security = @SecurityRequirement(name = "ApiKey")
    )
    @GetMapping("/{connectorCode}")
    public SuccessResponse<Map<String, ConnectorToolSpec>> getTools(
            @AuthenticationPrincipal AgentPrincipal principal,
            @PathVariable("connectorCode") String connectorCode,
            @RequestParam(required = false) UUID connectionId) {
        return SuccessResponse.ok(toolCatalogService.toolsForConnector(
                principal.agentId(), principal.userId(), connectorCode, connectionId));
    }
}
