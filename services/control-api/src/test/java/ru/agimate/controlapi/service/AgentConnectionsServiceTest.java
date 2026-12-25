package ru.agimate.controlapi.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.controller.agent.dto.AgentConnectionResponse;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.enums.ConnectionAuthStatus;
import ru.agimate.controlapi.database.repositories.AgentConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AgentConnectionsService")
class AgentConnectionsServiceTest {

    private static final UUID AGENT_ID = UUID.randomUUID();

    @Mock
    private AgentConnectionRepository agentConnectionRepository;
    @Mock
    private ConnectionRepository connectionRepository;

    @InjectMocks
    private AgentConnectionsService service;

    private static AgentConnection binding(UUID connectionId) {
        return AgentConnection.builder().agentId(AGENT_ID).connectionId(connectionId).build();
    }

    private static Connection connection(UUID id, String connectorCode, String name) {
        return Connection.builder()
                .id(id)
                .connectorCode(connectorCode)
                .fullCode(connectorCode + "_main")
                .name(name)
                .enabled(true)
                .build();
    }

    @Nested
    @DisplayName("фильтр привязок")
    class Filtering {

        @Test
        @DisplayName("только привязанные и пригодные; выключенные, неавторизованные и удалённые скрыты")
        void onlyBoundAndUsable() {
            UUID usableId = UUID.randomUUID();
            UUID disabledId = UUID.randomUUID();
            UUID unauthorizedId = UUID.randomUUID();
            UUID deletedId = UUID.randomUUID();

            Connection usable = connection(usableId, "telegram", "My bot");
            Connection disabled = connection(disabledId, "telegram", "Off");
            disabled.setEnabled(false);
            Connection unauthorized = connection(unauthorizedId, "google", "Expired");
            unauthorized.setAuthStatus(ConnectionAuthStatus.AUTH_EXPIRED);

            when(agentConnectionRepository.findActiveByAgentId(AGENT_ID)).thenReturn(List.of(
                    binding(usableId), binding(disabledId), binding(unauthorizedId), binding(deletedId)));
            when(connectionRepository.findByIdInNotDeleted(
                    List.of(usableId, disabledId, unauthorizedId, deletedId)))
                    .thenReturn(List.of(usable, disabled, unauthorized));

            List<AgentConnectionResponse> result = service.listBound(AGENT_ID);

            assertEquals(List.of(new AgentConnectionResponse(
                    usableId, "telegram", null, "telegram_main", "My bot")), result);
        }

        @Test
        @DisplayName("нет привязок → пустой список")
        void empty() {
            when(agentConnectionRepository.findActiveByAgentId(AGENT_ID)).thenReturn(List.of());

            assertTrue(service.listBound(AGENT_ID).isEmpty());
        }
    }

    @Test
    @DisplayName("сортировка: по name (без имени — в конце), затем connectorCode, затем id")
    void sortedByNameThenCodeThenId() {
        UUID a = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID b = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID c = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID d = UUID.fromString("00000000-0000-0000-0000-000000000004");

        Connection namedB = connection(b, "zeta", "Alpha");
        Connection namedA = connection(a, "beta", "Alpha");
        Connection unnamed1 = connection(c, "beta", null);
        Connection unnamed2 = connection(d, "alpha", null);

        when(agentConnectionRepository.findActiveByAgentId(AGENT_ID))
                .thenReturn(List.of(binding(b), binding(a), binding(c), binding(d)));
        when(connectionRepository.findByIdInNotDeleted(List.of(b, a, c, d)))
                .thenReturn(List.of(namedB, namedA, unnamed1, unnamed2));

        List<UUID> order = service.listBound(AGENT_ID).stream().map(AgentConnectionResponse::id).toList();

        assertEquals(List.of(a, b, d, c), order);
    }
}
