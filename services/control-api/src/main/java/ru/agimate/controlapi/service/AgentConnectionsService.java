package ru.agimate.controlapi.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.controller.agent.dto.AgentConnectionResponse;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.repositories.AgentConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The connections an agent may work with: the active bindings ({@code agent_connections}) whose
 * connection is usable (enabled and authorised). The binding is the user's explicit grant; usability
 * is the precondition for the connection to serve traffic.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgentConnectionsService {

    private final AgentConnectionRepository agentConnectionRepository;
    private final ConnectionRepository connectionRepository;

    public List<AgentConnectionResponse> listBound(UUID agentId) {
        List<AgentConnection> bindings = agentConnectionRepository.findActiveByAgentId(agentId);
        if (bindings.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = bindings.stream().map(AgentConnection::getConnectionId).toList();
        Map<UUID, Connection> usable = connectionRepository.findByIdInNotDeleted(ids).stream()
                .filter(Connection::isUsable)
                .collect(Collectors.toMap(Connection::getId, Function.identity()));
        return ids.stream()
                .map(usable::get)
                .filter(connection -> connection != null)
                .map(connection -> new AgentConnectionResponse(
                        connection.getId(),
                        connection.getConnectorCode(),
                        connection.getSubCode(),
                        connection.getFullCode(),
                        connection.getName()))
                .sorted(Comparator.comparing(AgentConnectionResponse::name,
                                Comparator.nullsLast(String::compareTo))
                        .thenComparing(AgentConnectionResponse::connectorCode,
                                Comparator.nullsLast(String::compareTo))
                        .thenComparing(AgentConnectionResponse::id))
                .toList();
    }
}
