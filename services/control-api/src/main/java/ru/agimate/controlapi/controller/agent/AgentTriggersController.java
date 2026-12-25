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
import ru.agimate.controlapi.controller.agent.dto.AgentTriggerResponse;
import ru.agimate.controlapi.security.AgentPrincipal;
import ru.agimate.controlapi.service.AgentService;

import java.util.List;

@RestController
@RequestMapping(AgentTriggersController.PATH)
@RequiredArgsConstructor
@Tag(name = "Agent Triggers", description = "Triggers of bound connections via API Key")
public class AgentTriggersController {

    public static final String PATH = AgentController.PATH + "/triggers";

    private final AgentService agentService;

    @Operation(
            summary = "List triggers available to the agent",
            description = "Returns triggers of the agent's bound usable connections, one entry per connection, "
                    + "minus what ABAC denies",
            security = @SecurityRequirement(name = "ApiKey")
    )
    @GetMapping("/")
    public SuccessResponse<List<AgentTriggerResponse>> list(
            @AuthenticationPrincipal AgentPrincipal principal
    ) {
        return SuccessResponse.ok(agentService.getAvailableTriggers(principal.agentId()));
    }
}
