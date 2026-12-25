package ru.agimate.controlapi.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.controlapi.controller.agent.dto.AgentConnectionResponse;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.service.connection.AgentConnectionAccess;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The connections an agent may work with: active bindings to usable instances of the agent's user.
 * The binding is the user's explicit grant; usability is the precondition for serving traffic.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgentConnectionsService {

    private final AgentConnectionAccess connectionAccess;

    public List<AgentConnectionResponse> listBound(UUID agentId) {
        return connectionAccess.listUsable(agentId).stream()
                .map(AgentConnectionsService::toResponse)
                .sorted(Comparator.comparing(AgentConnectionResponse::name,
                                Comparator.nullsLast(String::compareTo))
                        .thenComparing(AgentConnectionResponse::connectorCode,
                                Comparator.nullsLast(String::compareTo))
                        .thenComparing(AgentConnectionResponse::id))
                .toList();
    }

    private static AgentConnectionResponse toResponse(Connection connection) {
        return new AgentConnectionResponse(
                connection.getId(),
                connection.getConnectorCode(),
                connection.getSubCode(),
                connection.getFullCode(),
                connection.getName());
    }
}
