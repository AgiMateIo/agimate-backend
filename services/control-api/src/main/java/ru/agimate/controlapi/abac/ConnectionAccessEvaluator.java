package ru.agimate.controlapi.abac;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.AgentConnectionPolicy;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.AgentConnectionPolicyRepository;
import ru.agimate.controlapi.database.repositories.AgentConnectionRepository;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The single ABAC evaluator on top of a binding, for both {@link PolicyKind}s. The model is
 * <b>default-allow gated by the binding</b>:
 * <ol>
 *   <li>no active {@link AgentConnection} (agent↔connection) → <b>deny</b> (the connector is unavailable);</li>
 *   <li>a rule {@code (binding, kind, name)} matching the exact name → its effect;</li>
 *   <li>otherwise a binding-wide rule ({@code name IS NULL}) → its effect;</li>
 *   <li>otherwise → <b>allow</b> (the default).</li>
 * </ol>
 * The winning rule's {@code params_filter} is carried into {@link AccessDecision} and applied at the
 * call site (where the arguments and parameters are).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectionAccessEvaluator {

    private final AgentConnectionRepository agentConnectionRepository;
    private final AgentConnectionPolicyRepository policyRepository;

    private record CacheKey(UUID agentId, UUID connectionId, PolicyKind kind, String name) {}

    private final Cache<CacheKey, AccessDecision> cache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(5))
            .build();

    public AccessDecision evaluate(UUID agentId, UUID connectionId, PolicyKind kind, String name) {
        var key = new CacheKey(agentId, connectionId, kind, name);
        return cache.get(key, k -> doEvaluate(agentId, connectionId, kind, name));
    }

    /** A convenience entry taking the connection_id as a string (= connections.id). An invalid UUID → deny. */
    public AccessDecision evaluate(UUID agentId, String connectionIdStr, PolicyKind kind, String name) {
        UUID connectionId;
        try {
            connectionId = UUID.fromString(connectionIdStr);
        } catch (IllegalArgumentException | NullPointerException e) {
            return AccessDecision.deny("Invalid connection id: " + connectionIdStr);
        }
        return evaluate(agentId, connectionId, kind, name);
    }

    /**
     * Decisions for many names of one binding: cached entries are reused, the rest are resolved from
     * one binding read and one policies read instead of two selects per tool.
     */
    public Map<String, AccessDecision> evaluateAll(UUID agentId, UUID connectionId, PolicyKind kind,
                                                   Collection<String> names) {
        if (names.isEmpty()) {
            return Map.of();
        }
        Map<String, AccessDecision> result = new HashMap<>();
        List<String> missing = new ArrayList<>();
        for (String name : names) {
            AccessDecision cached = cache.getIfPresent(new CacheKey(agentId, connectionId, kind, name));
            if (cached != null) {
                result.put(name, cached);
            } else {
                missing.add(name);
            }
        }
        if (missing.isEmpty()) {
            return result;
        }
        AgentConnection binding = agentConnectionRepository.findActiveBinding(agentId, connectionId).orElse(null);
        if (binding == null) {
            AccessDecision deny = AccessDecision.deny("Connector instance is not bound to the agent");
            for (String name : missing) {
                cache.put(new CacheKey(agentId, connectionId, kind, name), deny);
                result.put(name, deny);
            }
            return result;
        }
        Map<NameKey, AgentConnectionPolicy> exact = new HashMap<>();
        Map<PolicyKind, AgentConnectionPolicy> wildcard = new HashMap<>();
        for (AgentConnectionPolicy policy : policyRepository.findActiveByAgentConnectionId(binding.getId())) {
            if (policy.getName() == null) {
                wildcard.putIfAbsent(policy.getKind(), policy);
            } else {
                exact.putIfAbsent(new NameKey(policy.getKind(), policy.getName()), policy);
            }
        }
        for (String name : missing) {
            AgentConnectionPolicy winner = exact.get(new NameKey(kind, name));
            if (winner == null) {
                winner = wildcard.get(kind);
            }
            AccessDecision decision = decisionFor(winner);
            cache.put(new CacheKey(agentId, connectionId, kind, name), decision);
            result.put(name, decision);
        }
        return result;
    }

    public void invalidateByAgent(UUID agentId) {
        cache.asMap().keySet().removeIf(key -> key.agentId().equals(agentId));
    }

    public void invalidateByConnection(UUID connectionId) {
        cache.asMap().keySet().removeIf(key -> key.connectionId().equals(connectionId));
    }

    private record NameKey(PolicyKind kind, String name) {}

    private AccessDecision doEvaluate(UUID agentId, UUID connectionId, PolicyKind kind, String name) {
        AgentConnection binding = agentConnectionRepository.findActiveBinding(agentId, connectionId).orElse(null);
        if (binding == null) {
            return AccessDecision.deny("Connector instance is not bound to the agent");
        }

        List<AgentConnectionPolicy> resolved = policyRepository.resolve(binding.getId(), kind, name);
        return decisionFor(resolved.isEmpty() ? null : resolved.get(0));
    }

    private static AccessDecision decisionFor(AgentConnectionPolicy winner) {
        if (winner == null) {
            return AccessDecision.allow(null); // default-allow once a binding exists
        }
        if (winner.getEffect() == AccessEffect.DENY) {
            return AccessDecision.deny(
                    "Denied by policy (" + (winner.isBindingWide() ? "binding-wide" : winner.getName()) + ")",
                    winner.getId());
        }
        return AccessDecision.allow(winner.getId(), winner.getParamsFilter());
    }
}
