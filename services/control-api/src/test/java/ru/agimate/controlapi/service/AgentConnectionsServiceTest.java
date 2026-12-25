package ru.agimate.controlapi.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.controller.agent.dto.AgentConnectionResponse;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.service.connection.AgentConnectionAccess;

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
    private AgentConnectionAccess connectionAccess;

    @InjectMocks
    private AgentConnectionsService service;

    private static Connection connection(UUID id, String connectorCode, String name) {
        return Connection.builder()
                .id(id)
                .connectorCode(connectorCode)
                .fullCode(connectorCode + "_main")
                .name(name)
                .enabled(true)
                .build();
    }

    @Test
    @DisplayName("отдаёт только то, что вернул список пригодных привязок агента")
    void mapsUsableBindings() {
        UUID id = UUID.randomUUID();
        when(connectionAccess.listUsable(AGENT_ID)).thenReturn(List.of(connection(id, "telegram", "My bot")));

        assertEquals(List.of(new AgentConnectionResponse(
                        id, "telegram", null, "telegram_main", "My bot")),
                service.listBound(AGENT_ID));
    }

    @Test
    @DisplayName("нет привязок → пустой список")
    void empty() {
        when(connectionAccess.listUsable(AGENT_ID)).thenReturn(List.of());

        assertTrue(service.listBound(AGENT_ID).isEmpty());
    }

    @Test
    @DisplayName("сортировка: по name (без имени — в конце), затем connectorCode, затем id")
    void sortedByNameThenCodeThenId() {
        UUID a = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID b = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID c = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID d = UUID.fromString("00000000-0000-0000-0000-000000000004");

        when(connectionAccess.listUsable(AGENT_ID)).thenReturn(List.of(
                connection(b, "zeta", "Alpha"),
                connection(a, "beta", "Alpha"),
                connection(c, "beta", null),
                connection(d, "alpha", null)));

        List<UUID> order = service.listBound(AGENT_ID).stream().map(AgentConnectionResponse::id).toList();

        assertEquals(List.of(a, b, d, c), order);
    }
}
