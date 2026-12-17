package ru.agimate.controlapi.abac;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.AgentConnectionPolicy;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.AgentConnectionPolicyRepository;
import ru.agimate.controlapi.database.repositories.AgentConnectionRepository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("ConnectionAccessEvaluator — пакетная оценка и кэш")
class ConnectionAccessEvaluatorTest {

    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();
    private static final UUID BINDING_ID = UUID.randomUUID();

    private final AgentConnectionRepository agentConnectionRepository = mock(AgentConnectionRepository.class);
    private final AgentConnectionPolicyRepository policyRepository = mock(AgentConnectionPolicyRepository.class);
    private final ConnectionAccessEvaluator evaluator =
            new ConnectionAccessEvaluator(agentConnectionRepository, policyRepository);

    private static AgentConnectionPolicy policy(String name, AccessEffect effect) {
        return policy(PolicyKind.TOOL, name, effect, null);
    }

    private static AgentConnectionPolicy policy(PolicyKind kind, String name, AccessEffect effect,
                                                Map<String, Object> paramsFilter) {
        return AgentConnectionPolicy.builder()
                .id(UUID.randomUUID())
                .agentConnectionId(BINDING_ID)
                .kind(kind)
                .name(name)
                .effect(effect)
                .paramsFilter(paramsFilter)
                .build();
    }

    private void bindingExists() {
        when(agentConnectionRepository.findActiveBinding(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.of(AgentConnection.builder()
                        .id(BINDING_ID).agentId(AGENT_ID).connectionId(CONNECTION_ID).build()));
    }

    @Test
    @DisplayName("точное правило бьёт широкое, остальные получают широкое; два запроса на все имена")
    void resolvesAllNamesFromOnePolicyRead() {
        AgentConnectionPolicy wildcard = policy(null, AccessEffect.DENY);
        AgentConnectionPolicy exactAllow = policy("allowed_tool", AccessEffect.ALLOW);
        when(agentConnectionRepository.findActiveBinding(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.of(AgentConnection.builder()
                        .id(BINDING_ID).agentId(AGENT_ID).connectionId(CONNECTION_ID).build()));
        when(policyRepository.findActiveByAgentConnectionId(BINDING_ID))
                .thenReturn(List.of(wildcard, exactAllow));

        Map<String, AccessDecision> decisions = evaluator.evaluateAll(AGENT_ID, CONNECTION_ID,
                PolicyKind.TOOL, List.of("allowed_tool", "other_tool"));

        assertTrue(decisions.get("allowed_tool").allowed());
        assertEquals(exactAllow.getId(), decisions.get("allowed_tool").matchedPolicyId());
        assertFalse(decisions.get("other_tool").allowed());
        assertEquals("Denied by policy (binding-wide)", decisions.get("other_tool").reason());
        verify(agentConnectionRepository, times(1)).findActiveBinding(AGENT_ID, CONNECTION_ID);
        verify(policyRepository, times(1)).findActiveByAgentConnectionId(BINDING_ID);
        verify(policyRepository, never()).resolve(any(), any(), any());
    }

    @Test
    @DisplayName("решения пакета кладутся в кэш: одиночный evaluate не идёт в БД")
    void batchPopulatesCache() {
        when(agentConnectionRepository.findActiveBinding(AGENT_ID, CONNECTION_ID))
                .thenReturn(Optional.of(AgentConnection.builder()
                        .id(BINDING_ID).agentId(AGENT_ID).connectionId(CONNECTION_ID).build()));
        when(policyRepository.findActiveByAgentConnectionId(BINDING_ID)).thenReturn(List.of());

        evaluator.evaluateAll(AGENT_ID, CONNECTION_ID, PolicyKind.TOOL, List.of("one_tool"));
        AccessDecision cached = evaluator.evaluate(AGENT_ID, CONNECTION_ID, PolicyKind.TOOL, "one_tool");

        assertTrue(cached.allowed());
        verify(agentConnectionRepository, times(1)).findActiveBinding(AGENT_ID, CONNECTION_ID);
        verify(policyRepository, times(1)).findActiveByAgentConnectionId(BINDING_ID);
    }

    @Test
    @DisplayName("точное DENY бьёт широкое ALLOW, TRIGGER-правило на TOOL не влияет")
    void exactDenyBeatsWildcardAllowAndKindsAreIsolated() {
        AgentConnectionPolicy wildcardAllow = policy(PolicyKind.TOOL, null, AccessEffect.ALLOW,
                Map.of("owner", "agimate"));
        AgentConnectionPolicy exactDeny = policy(PolicyKind.TOOL, "delete_tool", AccessEffect.DENY, null);
        AgentConnectionPolicy triggerDeny = policy(PolicyKind.TRIGGER, "push", AccessEffect.DENY, null);
        bindingExists();
        when(policyRepository.findActiveByAgentConnectionId(BINDING_ID))
                .thenReturn(List.of(wildcardAllow, exactDeny, triggerDeny));

        Map<String, AccessDecision> decisions = evaluator.evaluateAll(AGENT_ID, CONNECTION_ID,
                PolicyKind.TOOL, List.of("delete_tool", "other_tool"));

        assertFalse(decisions.get("delete_tool").allowed());
        assertEquals(exactDeny.getId(), decisions.get("delete_tool").matchedPolicyId());
        assertEquals("Denied by policy (delete_tool)", decisions.get("delete_tool").reason());
        assertTrue(decisions.get("other_tool").allowed());
        assertEquals(wildcardAllow.getId(), decisions.get("other_tool").matchedPolicyId());
        assertEquals(Map.of("owner", "agimate"), decisions.get("other_tool").paramsFilter());
    }

    @Test
    @DisplayName("invalidateByAgent сбрасывает решения, записанные пакетом в кэш")
    void invalidationClearsBatchCacheEntries() {
        bindingExists();
        when(policyRepository.findActiveByAgentConnectionId(BINDING_ID)).thenReturn(List.of());

        evaluator.evaluateAll(AGENT_ID, CONNECTION_ID, PolicyKind.TOOL, List.of("one_tool"));
        evaluator.invalidateByAgent(AGENT_ID);
        evaluator.evaluateAll(AGENT_ID, CONNECTION_ID, PolicyKind.TOOL, List.of("one_tool"));

        verify(agentConnectionRepository, times(2)).findActiveBinding(AGENT_ID, CONNECTION_ID);
        verify(policyRepository, times(2)).findActiveByAgentConnectionId(BINDING_ID);
    }

    @Test
    @DisplayName("без активной привязки все имена запрещены одним чтением")
    void missingBindingDeniesAll() {
        when(agentConnectionRepository.findActiveBinding(AGENT_ID, CONNECTION_ID)).thenReturn(Optional.empty());

        Map<String, AccessDecision> decisions = evaluator.evaluateAll(AGENT_ID, CONNECTION_ID,
                PolicyKind.TOOL, List.of("a", "b"));

        assertEquals(2, decisions.size());
        decisions.values().forEach(decision -> {
            assertFalse(decision.allowed());
            assertEquals("Connector instance is not bound to the agent", decision.reason());
        });
        verify(policyRepository, never()).findActiveByAgentConnectionId(any());
    }
}
