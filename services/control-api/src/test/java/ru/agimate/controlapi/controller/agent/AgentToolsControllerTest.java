package ru.agimate.controlapi.controller.agent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.security.AgentPrincipal;
import ru.agimate.controlapi.service.AgentService;
import ru.agimate.controlapi.service.tool.AgentToolCatalogService;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AgentToolsController")
class AgentToolsControllerTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final AgentPrincipal PRINCIPAL = new AgentPrincipal("agent", AGENT_ID, USER_ID);

    @Mock
    private AgentToolCatalogService catalogService;
    @Mock
    private AgentService agentService;

    @InjectMocks
    private AgentToolsController controller;

    @Test
    @DisplayName("getTools передаёт agentId, userId, connectorCode и connectionId в agent-scoped каталог")
    void getToolsIsAgentScoped() {
        UUID connectionId = UUID.randomUUID();
        ConnectorToolSpec spec = new ConnectorToolSpec("get_tasks", null, null, null, null, null, null, null);
        when(catalogService.toolsForConnector(AGENT_ID, USER_ID, "board", connectionId))
                .thenReturn(Map.of("get_tasks", spec));

        SuccessResponse<Map<String, ConnectorToolSpec>> response =
                controller.getTools(PRINCIPAL, "board", connectionId);

        assertEquals(Map.of("get_tasks", spec), response.getResponse());
    }
}
