package ru.agimate.controlapi.controller.manage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.AgentResponse;
import ru.agimate.controlapi.service.AgentService;
import ru.agimate.controlapi.service.AgenticTeamService;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ManageAgenticTeamController — состав команды")
class ManageAgenticTeamControllerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID TEAM_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();

    @Mock
    private AgenticTeamService agenticTeamService;
    @Mock
    private AgentService agentService;
    @InjectMocks
    private ManageAgenticTeamController controller;

    private final AgimateUserPrincipal principal = new AgimateUserPrincipal(USER_ID.toString());

    @Test
    @DisplayName("PUT /agentic-teams/{id}/agents/{agentId} назначает агента в команду")
    void assignAgentDelegatesToService() {
        AgentResponse response = mock(AgentResponse.class);
        when(agentService.assignToTeam(AGENT_ID, USER_ID, TEAM_ID)).thenReturn(response);

        SuccessResponse<AgentResponse> result = controller.assignAgent(principal, TEAM_ID, AGENT_ID);

        assertSame(response, result.getResponse());
        verify(agentService).assignToTeam(AGENT_ID, USER_ID, TEAM_ID);
    }

    @Test
    @DisplayName("DELETE /agentic-teams/{id}/agents/{agentId} исключает агента из команды")
    void removeAgentDelegatesToService() {
        SuccessResponse<Void> result = controller.removeAgent(principal, TEAM_ID, AGENT_ID);

        assertNull(result.getResponse());
        verify(agentService).removeFromTeam(AGENT_ID, USER_ID, TEAM_ID);
    }
}
