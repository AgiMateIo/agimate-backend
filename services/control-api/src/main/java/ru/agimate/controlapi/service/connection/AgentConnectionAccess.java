package ru.agimate.controlapi.service.connection;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;

import java.util.List;
import java.util.UUID;

/**
 * The one gate for «is this connection addressable to this agent»: an active binding, a connection
 * belonging to the agent's user (the repository joins it in), and — for a call — usability. The
 * ladder is fixed: not bound/foreign/deleted → 404 (existence is never disclosed), a mismatching
 * connector code → 400, bound but unusable → 403. ABAC policies are a separate gate.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgentConnectionAccess {

    private final ConnectionRepository connectionRepository;

    /** Active bindings to connections of the agent's user, in binding order. */
    public List<Connection> listBound(UUID agentId) {
        return connectionRepository.findBoundToAgent(agentId);
    }

    /** Bound and usable (enabled and authorised). */
    public List<Connection> listUsable(UUID agentId) {
        return listBound(agentId).stream().filter(Connection::isUsable).toList();
    }

    /** Bound to the agent and owned by its user; anything else is the same 404. */
    public Connection requireBound(UUID agentId, UUID connectionId) {
        return connectionRepository.findActiveBoundConnection(agentId, connectionId)
                .orElseThrow(() -> new NotFoundStatusException("Connection not found: " + connectionId));
    }

    /** {@link #requireBound}, then the requested connector code, then usability. */
    public Connection requireAccessible(UUID agentId, UUID connectionId, String connectorCode) {
        Connection connection = requireBound(agentId, connectionId);
        if (connectorCode != null && !connectorCode.isBlank()
                && !connectorCode.equals(connection.getConnectorCode())) {
            throw new BadRequestStatusException("Connection " + connectionId
                    + " does not belong to connector '" + connectorCode + "'");
        }
        if (!connection.isUsable()) {
            throw new ForbiddenStatusException("Connection is not available: disabled or not authorized");
        }
        return connection;
    }
}
