package ru.agimate.controlapi.service.connection;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.enums.ConnectionAuthStatus;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AgentConnectionAccess — лестница доступа к подключению")
class AgentConnectionAccessTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();

    @Mock
    private ConnectionRepository connectionRepository;

    @InjectMocks
    private AgentConnectionAccess access;

    private Connection connection() {
        return Connection.builder()
                .id(CONNECTION_ID)
                .connectorCode("board")
                .fullCode("board_main")
                .enabled(true)
                .build();
    }

    @Test
    @DisplayName("привязанное пригодное подключение с совпадающим кодом возвращается")
    void accessibleReturnsConnection() {
        Connection connection = connection();
        when(connectionRepository.findActiveBoundConnection(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.of(connection));

        assertSame(connection, access.requireAccessible(AGENT_ID, CONNECTION_ID, "board"));
    }

    @Test
    @DisplayName("пустой или отсутствующий connectorCode не сравнивается — код берётся из подключения")
    void blankConnectorCodeIsNotCompared() {
        Connection connection = connection();
        when(connectionRepository.findActiveBoundConnection(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.of(connection));

        assertSame(connection, access.requireAccessible(AGENT_ID, CONNECTION_ID, null));
        assertSame(connection, access.requireAccessible(AGENT_ID, CONNECTION_ID, " "));
    }

    @Test
    @DisplayName("непривязанное, чужое или удалённое подключение → 404")
    void notBoundIsNotFound() {
        when(connectionRepository.findActiveBoundConnection(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.empty());

        assertThrows(NotFoundStatusException.class, () -> access.requireBound(AGENT_ID, CONNECTION_ID));
    }

    @Test
    @DisplayName("непривязанное подключение + несовпадающий код → 404: существование и код не раскрываются")
    void notBoundWithWrongCodeIsStillNotFound() {
        when(connectionRepository.findActiveBoundConnection(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.empty());

        assertThrows(NotFoundStatusException.class,
                () -> access.requireAccessible(AGENT_ID, CONNECTION_ID, "platform"));
    }

    @Test
    @DisplayName("выключенное подключение с совпадающим кодом → 403")
    void disabledIsForbidden() {
        Connection connection = connection();
        connection.setEnabled(false);
        when(connectionRepository.findActiveBoundConnection(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.of(connection));

        assertThrows(ForbiddenStatusException.class,
                () -> access.requireAccessible(AGENT_ID, CONNECTION_ID, "board"));
    }

    @Test
    @DisplayName("неавторизованное подключение → 403")
    void unauthorizedIsForbidden() {
        Connection connection = connection();
        connection.setAuthStatus(ConnectionAuthStatus.AUTH_EXPIRED);
        when(connectionRepository.findActiveBoundConnection(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.of(connection));

        assertThrows(ForbiddenStatusException.class,
                () -> access.requireAccessible(AGENT_ID, CONNECTION_ID, "board"));
    }

    @Test
    @DisplayName("привязанное подключение + несовпадающий код → 400 без настоящего кода коннектора в сообщении")
    void mismatchIsBadRequestWithoutRealCode() {
        when(connectionRepository.findActiveBoundConnection(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.of(connection()));

        BadRequestStatusException e = assertThrows(BadRequestStatusException.class,
                () -> access.requireAccessible(AGENT_ID, CONNECTION_ID, "platform"));

        assertTrue(e.getMessage().contains("platform"));
        assertFalse(e.getMessage().contains("board"));
    }

    @Test
    @DisplayName("выключенное подключение с несовпадающим кодом → 400: код проверяется до пригодности")
    void mismatchBeforeUsability() {
        Connection connection = connection();
        connection.setEnabled(false);
        when(connectionRepository.findActiveBoundConnection(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.of(connection));

        assertThrows(BadRequestStatusException.class,
                () -> access.requireAccessible(AGENT_ID, CONNECTION_ID, "platform"));
    }

    @Test
    @DisplayName("listUsable отбрасывает выключенные и неавторизованные, сохраняя порядок")
    void listUsableFilters() {
        Connection usable = connection();
        Connection disabled = Connection.builder().id(UUID.randomUUID()).connectorCode("time")
                .enabled(false).build();
        Connection unauthorized = Connection.builder().id(UUID.randomUUID()).connectorCode("time")
                .authStatus(ConnectionAuthStatus.PENDING_AUTH).build();
        when(connectionRepository.findBoundToAgent(AGENT_ID))
                .thenReturn(List.of(disabled, usable, unauthorized));

        assertEquals(List.of(usable), access.listUsable(AGENT_ID));
    }

    @Test
    @DisplayName("listBound возвращает связанные подключения в порядке запроса")
    void listBoundReturnsRepositoryOrder() {
        Connection first = connection();
        Connection second = Connection.builder().id(UUID.randomUUID()).connectorCode("time").build();
        when(connectionRepository.findBoundToAgent(AGENT_ID)).thenReturn(List.of(first, second));

        assertEquals(List.of(first, second), access.listBound(AGENT_ID));
    }
}
