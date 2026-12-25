package ru.agimate.controlapi.controller.agent;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.agent.dto.AgentConnectionResponse;
import ru.agimate.controlapi.security.AgentPrincipal;
import ru.agimate.controlapi.service.AgentConnectionsService;

import java.util.List;

@RestController
@RequestMapping(AgentConnectionsController.PATH)
@RequiredArgsConstructor
@Tag(name = "Agent Connections", description = "Connections bound to the agent via API Key")
public class AgentConnectionsController {

    public static final String PATH = AgentController.PATH + "/connections";

    private final AgentConnectionsService agentConnectionsService;

    @Operation(
            summary = "List connections available to the agent",
            description = "Returns the active bindings of the authenticated agent whose connection is enabled and "
                    + "authorized. A connection the agent is not bound to is never listed, and calling it is "
                    + "refused: the binding is the grant, ABAC narrows it per tool.",
            security = @SecurityRequirement(name = "ApiKey")
    )
    @GetMapping("/")
    public SuccessResponse<List<AgentConnectionResponse>> list(
            @AuthenticationPrincipal AgentPrincipal principal
    ) {
        return SuccessResponse.ok(agentConnectionsService.listBound(principal.agentId()));
    }
}
