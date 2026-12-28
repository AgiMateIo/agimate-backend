package ru.agimate.controlapi.service;

import ru.agimate.common.rest.PageRequests;
import ru.agimate.controlapi.service.connection.AgentConnectionAccess;
import ru.agimate.controlapi.service.connection.ConnectionNamespaces;
import ru.agimate.controlapi.service.tool.AgentToolCatalogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.common.rest.error.ValidationErrorStatusException;
import ru.agimate.agentworker.ToolNames;
import ru.agimate.controlapi.abac.AccessDecision;
import ru.agimate.controlapi.abac.ConnectionAccessEvaluator;
import ru.agimate.controlapi.connectors.core.ConnectorRegistry;
import ru.agimate.controlapi.connectors.core.TriggerProvider;
import ru.agimate.controlapi.controller.agent.dto.AgentConfigResponse;
import ru.agimate.controlapi.controller.agent.dto.AgentContextResponse;
import ru.agimate.controlapi.controller.agent.dto.AgentToolResponse;
import ru.agimate.controlapi.controller.agent.dto.AgentTriggerResponse;
import ru.agimate.controlapi.controller.manage.dto.AgentResponse;
import ru.agimate.controlapi.controller.manage.dto.AgentSkillSummary;
import ru.agimate.controlapi.controller.manage.dto.CreateAgentRequest;
import ru.agimate.controlapi.controller.manage.dto.PatchAgentRequest;
import ru.agimate.controlapi.controller.manage.dto.UpdateAgentRequest;
import ru.agimate.controlapi.controller.manage.dto.llm.AgentLlmResponse;
import ru.agimate.controlapi.database.entities.Agent;
import ru.agimate.controlapi.database.entities.AgentConnection;
import ru.agimate.controlapi.database.entities.AgentPreset;
import ru.agimate.controlapi.database.entities.AgenticTeam;
import ru.agimate.controlapi.database.entities.Connection;
import ru.agimate.controlapi.database.entities.ConnectionTrigger;
import ru.agimate.controlapi.database.entities.Connector;
import ru.agimate.controlapi.database.enums.AgentType;
import ru.agimate.controlapi.database.enums.LlmSource;
import ru.agimate.controlapi.service.dto.agent.AgentCreateCommand;
import ru.agimate.controlapi.service.dto.agent.AgentUpdateCommand;
import ru.agimate.controlapi.service.dto.agent.TeamChange;
import ru.agimate.controlapi.database.enums.PolicyKind;
import ru.agimate.controlapi.database.repositories.AgentPresetRepository;
import ru.agimate.controlapi.database.repositories.AgentRepository;
import ru.agimate.controlapi.database.repositories.AgentSkillRepository;
import ru.agimate.controlapi.database.repositories.ChannelRepository;
import ru.agimate.controlapi.database.repositories.AgenticTeamRepository;
import ru.agimate.controlapi.database.repositories.ConnectionRepository;
import ru.agimate.controlapi.database.repositories.ConnectionTriggerRepository;
import ru.agimate.controlapi.database.repositories.ConnectorJobRepository;
import ru.agimate.controlapi.database.repositories.ConnectorRepository;
import ru.agimate.controlapi.database.repositories.SecretRepository;
import ru.agimate.controlapi.database.repositories.SkillRepository;
import ru.agimate.controlapi.database.entities.AgentSkill;
import ru.agimate.controlapi.database.entities.Secret;
import ru.agimate.controlapi.database.entities.Skill;
import ru.agimate.controlapi.service.connection.ConnectionBindingService;
import ru.agimate.controlapi.service.secret.SecretService;
import ru.agimate.controlapi.util.AgentNames;
import ru.agimate.controlapi.service.http.PublicOnlyHttp;
import ru.agimate.common.security.keys.AppKeyUtils;
import ru.agimate.common.security.keys.GeneratedAppKey;
import ru.agimate.common.net.TargetNotAllowedException;

import ru.agimate.controlapi.service.mcp.oauth.McpGrantService;
import ru.agimate.controlapi.database.enums.ContentLanguage;
import ru.agimate.controlapi.service.seed.ContentLanguageResolver;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AgentService {

    public static final String AGENT_KEY_PREFIX = "agnt";
    /** The Authorization header of outbound webhooks (a single value, AAD owner = agent.id). */
    public static final String WEBHOOK_AUTH_SECRET_ENTITY = "agent_webhook_auth";
    /** System skills bound to an agent exactly while it belongs to an agentic team. */
    static final List<String> TEAM_SKILL_NAMES = List.of("agents", "board");

    private final AgentRepository agentRepository;
    private final AgentConnectionAccess connectionAccess;
    private final ConnectionRepository connectionRepository;
    private final ConnectorRepository connectorRepository;
    private final ConnectorRegistry connectorRegistry;
    private final AgentToolCatalogService agentToolCatalogService;
    private final ConnectionTriggerRepository connectionTriggerRepository;
    private final ConnectionAccessEvaluator accessEvaluator;
    private final ConnectionBindingService connectionBindingService;
    private final AgentSkillRepository agentSkillRepository;
    private final AgentSkillService agentSkillService;
    private final AgentPresetRepository agentPresetRepository;
    private final AgenticTeamRepository agenticTeamRepository;
    private final AgentLlmService agentLlmService;
    private final ConnectorJobRepository connectorJobRepository;
    private final ChannelRepository channelRepository;
    private final PublicOnlyHttp publicOnlyHttp;
    private final AgentDeliveryService agentDeliveryService;
    private final SecretRepository secretRepository;
    private final SecretService secretService;
    private final SkillRepository skillRepository;
    private final McpGrantService mcpGrantService;
    private final ContentLanguageResolver contentLanguageResolver;
    private final AgentStarterService agentStarterService;

    public Page<AgentResponse> getAllForUser(UUID userId, UUID agenticTeamId, String search, int page, int size) {
        if (agenticTeamId != null) {
            agenticTeamRepository.findById(agenticTeamId)
                    .orElseThrow(() -> new NotFoundStatusException("Agentic team not found"));
        }
        String normalizedSearch = (search == null || search.isBlank()) ? null : search.trim();
        // Newest first, id as the tiebreak: without an order PostgreSQL is free to return the same
        // row on two pages and skip another one entirely.
        Page<Agent> agents = agentRepository.searchForUser(
                userId, agenticTeamId, normalizedSearch,
                PageRequests.of(page, size,
                        Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"))));

        List<UUID> teamIds = agents.getContent().stream()
                .map(Agent::getAgenticTeamId)
                .filter(id -> id != null)
                .distinct()
                .toList();
        Map<UUID, AgenticTeam> teamsById = agenticTeamRepository.findAllById(teamIds).stream()
                .collect(Collectors.toMap(AgenticTeam::getId, Function.identity()));

        List<UUID> agentIds = agents.getContent().stream().map(Agent::getId).toList();
        Map<UUID, List<AgentSkillSummary>> skillsByAgent = loadSkillSummaries(agentIds);
        Map<UUID, List<AgentLlmResponse>> llmsByAgent = agentLlmService.listForAgents(agents.getContent());

        return agents.map(agent -> {
            var team = agent.getAgenticTeamId() != null ? teamsById.get(agent.getAgenticTeamId()) : null;
            var skills = skillsByAgent.getOrDefault(agent.getId(), List.of());
            var llms = llmsByAgent.getOrDefault(agent.getId(), List.of());
            return AgentResponse.from(agent, team, skills, llms);
        });
    }

    private Map<UUID, List<AgentSkillSummary>> loadSkillSummaries(Collection<UUID> agentIds) {
        if (agentIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<AgentSkillSummary>> result = new HashMap<>();
        for (Object[] row : agentSkillRepository.findSkillSummariesByAgentIdIn(agentIds)) {
            UUID agentId = (UUID) row[0];
            UUID skillId = (UUID) row[1];
            String skillName = (String) row[2];
            result.computeIfAbsent(agentId, k -> new ArrayList<>())
                    .add(new AgentSkillSummary(skillId, skillName));
        }
        return result;
    }

    public Agent findById(UUID id) {
        return agentRepository.findById(id)
                .orElseThrow(() -> new NotFoundStatusException("Agent not found"));
    }

    public AgentResponse getById(UUID id, UUID userId) {
        Agent agent = findById(id);
        if (!agent.getUserId().equals(userId)) {
            throw new NotFoundStatusException("Agent not found");
        }
        return detailResponse(agent);
    }

    public AgentConfigResponse getConfigById(UUID agentId) {
        Agent agent = findById(agentId);

        List<AgentToolResponse> toolDefinitions = agentToolCatalogService.availableTools(agentId);
        List<String> triggerNames = List.copyOf(availableTriggerNames(agent));

        return new AgentConfigResponse(
                agent.getId(),
                agent.getInstructions(),
                toolDefinitions,
                triggerNames
        );
    }

    public AgentContextResponse getContextById(UUID agentId) {
        Agent agent = findById(agentId);

        AgentContextResponse.Self self = new AgentContextResponse.Self(
                agent.getId(),
                agent.getName(),
                agent.getDescription(),
                agent.getInstructions()
        );

        AgentContextResponse.Team team = null;
        List<AgentContextResponse.TeamAgent> teamAgents = List.of();

        if (agent.getAgenticTeamId() != null) {
            AgenticTeam teamEntity = agenticTeamRepository.findById(agent.getAgenticTeamId()).orElse(null);
            if (teamEntity != null) {
                team = new AgentContextResponse.Team(
                        teamEntity.getId(),
                        teamEntity.getName(),
                        teamEntity.getDescription()
                );
                teamAgents = agentRepository
                        .findByUserIdAndAgenticTeamId(agent.getUserId(), teamEntity.getId())
                        .stream()
                        .map(a -> new AgentContextResponse.TeamAgent(
                                a.getId(),
                                a.getName(),
                                a.getDescription()
                        ))
                        .toList();
            }
        }

        return new AgentContextResponse(self, team, teamAgents);
    }

    /** Tools of the agent's bindings — the per-connection catalog with schemas, see {@link AgentToolCatalogService}. */
    public List<AgentToolResponse> getAvailableTools(UUID agentId) {
        findById(agentId);
        return agentToolCatalogService.availableTools(agentId);
    }

    /** Triggers of the agent's bindings with ownership per connection, minus what ABAC denies. */
    public List<AgentTriggerResponse> getAvailableTriggers(UUID agentId) {
        Agent agent = findById(agentId);
        Set<String> takenDisplayNames = new HashSet<>();
        List<AgentTriggerResponse> result = new ArrayList<>();
        for (Connection connection : connectionAccess.listUsable(agent.getId())) {
            Connector connector = connectorRepository.findById(connection.getConnectorCode()).orElse(null);
            if (connector == null || connector.getDefinitionBinding() == null) {
                continue;
            }
            Set<String> names = triggerNamesOf(connector, connection);
            Map<String, AccessDecision> decisions = accessEvaluator.evaluateAll(
                    agent.getId(), connection.getId(), PolicyKind.TRIGGER, names);
            String namespace = ConnectionNamespaces.of(connectorRegistry, connection);
            names.stream().sorted().forEach(name -> {
                AccessDecision decision = decisions.get(name);
                if (decision == null || !decision.allowed()) {
                    return;
                }
                String displayName = ToolNames.unique(takenDisplayNames,
                        namespace.isBlank() ? name : namespace + "." + name);
                takenDisplayNames.add(displayName);
                result.add(new AgentTriggerResponse(connection.getId(), connection.getConnectorCode(),
                        connection.getFullCode(), name, displayName));
            });
        }
        return result;
    }

    private Set<String> availableTriggerNames(Agent agent) {
        Set<String> names = new LinkedHashSet<>();
        for (Connection connection : connectionAccess.listUsable(agent.getId())) {
            Connector connector = connectorRepository.findById(connection.getConnectorCode()).orElse(null);
            if (connector == null || connector.getDefinitionBinding() == null) {
                continue;
            }
            for (String name : triggerNamesOf(connector, connection)) {
                if (accessEvaluator.evaluate(agent.getId(), connection.getId(), PolicyKind.TRIGGER, name).allowed()) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private Set<String> triggerNamesOf(Connector connector, Connection connection) {
        return switch (connector.getDefinitionBinding()) {
            case STATIC -> connectorRegistry.findCapability(connector.getCode(), TriggerProvider.class)
                    .map(p -> p.getTriggers().keySet()).orElse(Set.of());
            case DYNAMIC -> connectionTriggerRepository.findActiveByConnectionId(connection.getId()).stream()
                    .map(ConnectionTrigger::getName).collect(Collectors.toSet());
        };
    }

    @Transactional
    public AgentCreateResult create(UUID userId, CreateAgentRequest request) {
        return create(userId, new AgentCreateCommand(
                request.name(), request.description(), request.instructions(), request.type(),
                request.webhookUrl(), request.webhookAuthHeader(), request.agenticTeamId(),
                request.skillIds(), request.presetName(), contentLanguageResolver.requestLanguage()));
    }

    @Transactional
    public AgentCreateResult create(UUID userId, AgentCreateCommand command) {
        AgentType type = command.type() != null
                ? command.type() : AgentType.CENTRIFUGO;
        validateWebhookFields(type, command.webhookUrl());

        AgenticTeam team = null;
        if (command.agenticTeamId() != null) {
            team = agenticTeamRepository.findById(command.agenticTeamId())
                    .orElseThrow(() -> new NotFoundStatusException("Agentic team not found"));
            if (!team.getUserId().equals(userId)) {
                throw new ForbiddenStatusException("Access denied to the specified team");
            }
        }

        ContentLanguage language = command.language() != null ? command.language() : contentLanguageResolver.defaultLanguage();
        AgentPreset preset = validatedPreset(command.presetName(), language);
        String presetName = preset != null ? preset.getName() : null;

        GeneratedAppKey generatedKey = AppKeyUtils.generate(AGENT_KEY_PREFIX);

        Agent agent = Agent.builder()
                .keyHash(generatedKey.secretHash())
                .keyId(generatedKey.keyId())
                .userId(userId)
                .name(AgentNames.unique(command.name(), agentRepository.findNamesByUserId(userId)))
                .description(command.description())
                .instructions(command.instructions())
                .type(type)
                .webhookUrl(command.webhookUrl())
                .agenticTeamId(team != null ? team.getId() : null)
                .presetName(presetName)
                .language(language)
                .build();
        // The id is generated by the database — the auth header's secret (AAD-bound to agent.id) is stored after the save.
        agent = agentRepository.save(agent);
        applyWebhookAuthHeader(agent, command.webhookAuthHeader());
        if (preset != null) {
            agentStarterService.copyFromPreset(agent, preset);
        }

        // The wizard's skills go in the same transaction: the agent is created with its final set at once.
        Set<UUID> skillIds = command.skillIds() != null ? new LinkedHashSet<>(command.skillIds()) : new LinkedHashSet<>();
        for (UUID skillId : skillIds) {
            agentSkillService.create(agent.getId(), skillId, userId);
        }
        if (team != null) {
            ensureTeamSkills(agent, userId);
        }

        log.info("Created agent id={}, user={}, preset={}", agent.getId(), userId, presetName);
        return new AgentCreateResult(agent, team, generatedKey.fullKey());
    }

    @Transactional
    public AgentResponse assignToTeam(UUID agentId, UUID userId, UUID teamId) {
        Agent agent = ownedAgent(agentId, userId);
        resolveOwnedTeam(teamId, userId);
        if (!teamId.equals(agent.getAgenticTeamId())) {
            agent.setAgenticTeamId(teamId);
            agent = agentRepository.save(agent);
        }
        ensureTeamSkills(agent, userId);
        log.info("Assigned agent id={} to team id={}", agentId, teamId);
        return detailResponse(agent);
    }

    @Transactional
    public void removeFromTeam(UUID agentId, UUID userId, UUID teamId) {
        Agent agent = ownedAgent(agentId, userId);
        if (agent.getAgenticTeamId() == null || !teamId.equals(agent.getAgenticTeamId())) {
            return;
        }
        agent.setAgenticTeamId(null);
        agent = agentRepository.save(agent);
        removeTeamSkills(agent, userId);
        log.info("Removed agent id={} from team id={}", agentId, teamId);
    }

    private AgenticTeam resolveOwnedTeam(UUID teamId, UUID userId) {
        AgenticTeam team = agenticTeamRepository.findById(teamId)
                .orElseThrow(() -> new NotFoundStatusException("Agentic team not found"));
        if (!team.getUserId().equals(userId)) {
            throw new ForbiddenStatusException("Access denied to the specified team");
        }
        return team;
    }

    /**
     * Team membership is the consent for the team skills: every missing system skill from
     * {@link #TEAM_SKILL_NAMES} is bound unless a skill with that name is already bound (the model
     * addresses skills by name). Absent from the catalogue (a seed that has not run) is skipped,
     * never a failure of the membership change.
     */
    private void ensureTeamSkills(Agent agent, UUID userId) {
        List<AgentSkill> bindings = agentSkillRepository.findByAgentId(agent.getId());
        Set<String> boundNames = new HashSet<>();
        if (!bindings.isEmpty()) {
            List<UUID> skillIds = bindings.stream().map(AgentSkill::getSkillId).toList();
            skillRepository.findByIdInNotDeleted(skillIds).forEach(skill -> boundNames.add(skill.getName()));
        }
        ContentLanguage language = agent.getLanguage() != null
                ? agent.getLanguage() : contentLanguageResolver.defaultLanguage();
        for (String name : TEAM_SKILL_NAMES) {
            if (boundNames.contains(name)) {
                continue;
            }
            Optional<UUID> skillId = teamSkill(name, language);
            if (skillId.isPresent()) {
                agentSkillService.create(agent.getId(), skillId.get(), userId);
                boundNames.add(name);
            }
        }
    }

    private void removeTeamSkills(Agent agent, UUID userId) {
        List<AgentSkill> bindings = agentSkillRepository.findByAgentId(agent.getId());
        if (bindings.isEmpty()) {
            return;
        }
        List<Skill> skills = skillRepository.findByIdInNotDeleted(
                bindings.stream().map(AgentSkill::getSkillId).toList());
        for (Skill skill : skills) {
            if (SystemSkillBootstrap.SYSTEM_USER_ID.equals(skill.getUserId())
                    && TEAM_SKILL_NAMES.contains(skill.getName())) {
                agentSkillService.delete(agent.getId(), skill.getId(), userId);
            }
        }
    }

    private Optional<UUID> teamSkill(String name, ContentLanguage language) {
        Optional<UUID> skill = skillRepository
                .findByNameInLanguage(SystemSkillBootstrap.SYSTEM_USER_ID, name, language)
                .map(Skill::getId);
        if (skill.isEmpty()) {
            log.warn("System skill '{}' is not seeded — an agent joins its team without it", name);
        }
        return skill;
    }

    /**
     * The preset the wizard started from — a funnel label; the label must exist, a typo is a BadRequest.
     * Looked up in the caller's catalogue — the one the gallery showed — so the agent speaks the language
     * its preset's instructions are written in.
     */
    private AgentPreset validatedPreset(String presetName, ContentLanguage language) {
        if (presetName == null || presetName.isBlank()) {
            return null;
        }
        String name = presetName.strip();
        return agentPresetRepository.findByNameAndLanguage(name, language)
                .orElseThrow(() -> new BadRequestStatusException("Unknown preset name: " + name));
    }

    @Transactional
    public AgentCreateResult regenerateKey(UUID id, UUID userId) {
        Agent agent = ownedAgent(id, userId);

        GeneratedAppKey generatedKey = AppKeyUtils.generate(AGENT_KEY_PREFIX);
        agent.setKeyHash(generatedKey.secretHash());
        agent.setKeyId(generatedKey.keyId());
        agent = agentRepository.save(agent);

        var team = resolveTeam(agent.getAgenticTeamId());

        log.info("Regenerated key for agent id={}", id);
        return new AgentCreateResult(agent, team, generatedKey.fullKey());
    }

    @Transactional
    public AgentResponse update(UUID id, UUID userId, UpdateAgentRequest request) {
        return update(id, userId, new AgentUpdateCommand(
                request.name(), request.description(), request.instructions(), request.type(),
                request.webhookUrl(), request.webhookAuthHeader(), request.enabled()));
    }

    @Transactional
    public AgentResponse update(UUID id, UUID userId, AgentUpdateCommand command) {
        Agent agent = ownedAgent(id, userId);

        AgentType type = command.type() != null
                ? command.type() : agent.getType();
        validateWebhookFields(type, command.webhookUrl());
        requireChannelsCanFollowTheType(agent, type);

        if (command.name() != null) {
            agent.setName(command.name());
        }
        agent.setDescription(command.description());
        agent.setInstructions(command.instructions());
        agent.setType(type);
        agent.setWebhookUrl(command.webhookUrl());
        applyWebhookAuthHeader(agent, command.webhookAuthHeader());
        if (command.enabled() != null) {
            agent.setEnabled(command.enabled());
        }
        agent = agentRepository.save(agent);

        log.info("Updated agent id={}", id);
        return detailResponse(agent);
    }

    @Transactional
    public AgentResponse patch(UUID id, UUID userId, PatchAgentRequest request) {
        return patch(id, userId, new AgentUpdateCommand(
                request.name(), request.description(), request.instructions(), request.type(),
                request.webhookUrl(), request.webhookAuthHeader(), request.enabled()));
    }

    /**
     * The partial counterpart of {@link #update}: {@code null} means "the field was not sent" and keeps
     * its value, an empty string is the explicit erase. The webhook pair is normalized here rather than
     * by the caller — an agent that stops being WEBHOOK keeps an address and a secret nothing will read
     * again, and every client would otherwise have to remember to clear them.
     *
     * @param command the same record {@link #update} takes, read with PATCH semantics
     */
    @Transactional
    public AgentResponse patch(UUID id, UUID userId, AgentUpdateCommand command) {
        return patch(id, userId, command, null);
    }

    @Transactional
    public AgentResponse patch(UUID id, UUID userId, AgentUpdateCommand command, TeamChange teamChange) {
        Agent agent = ownedAgent(id, userId);
        if (teamChange != null && teamChange.teamId() != null) {
            resolveOwnedTeam(teamChange.teamId(), userId);
        }
        UUID previousTeamId = agent.getAgenticTeamId();

        AgentType type = command.type() != null ? command.type() : agent.getType();
        boolean leavesWebhook = agent.getType() == AgentType.WEBHOOK && type != AgentType.WEBHOOK;
        String webhookUrl = leavesWebhook ? null
                : command.webhookUrl() != null ? cleared(command.webhookUrl()) : agent.getWebhookUrl();

        validateWebhookFields(type, webhookUrl);
        requireChannelsCanFollowTheType(agent, type);

        if (command.name() != null) {
            if (cleared(command.name()) == null) {
                throw new ValidationErrorStatusException("name", "Name must not be blank");
            }
            agent.setName(command.name());
        }
        if (command.description() != null) {
            agent.setDescription(cleared(command.description()));
        }
        if (command.instructions() != null) {
            agent.setInstructions(cleared(command.instructions()));
        }
        agent.setType(type);
        agent.setWebhookUrl(webhookUrl);
        if (leavesWebhook || command.webhookAuthHeader() != null) {
            applyWebhookAuthHeader(agent, leavesWebhook ? null : command.webhookAuthHeader());
        }
        if (command.enabled() != null) {
            agent.setEnabled(command.enabled());
        }
        if (teamChange != null) {
            agent.setAgenticTeamId(teamChange.teamId());
        }
        agent = agentRepository.save(agent);

        if (teamChange != null) {
            if (teamChange.teamId() != null) {
                ensureTeamSkills(agent, userId);
            } else if (previousTeamId != null) {
                removeTeamSkills(agent, userId);
            }
        }

        log.info("Patched agent id={}", id);
        return detailResponse(agent);
    }

    @Transactional
    public AgentResponse switchLlmSource(UUID id, UUID userId, LlmSource source) {
        Agent agent = ownedAgent(id, userId);
        if (agent.getLlmSource() != source) {
            agent.setLlmSource(source);
            agent = agentRepository.save(agent);
            log.info("Switched agent {} LLM source to {}", id, source);
        }
        return detailResponse(agent);
    }

    @Transactional
    public void delete(UUID id, UUID userId) {
        Agent agent = ownedAgent(id, userId);

        // We drop every binding together with its policies: the mode rows and the external instances live on
        // (they do not belong to the agent), but an orphaned binding's rules must not remain.
        connectionBindingService.detachAgent(agent.getId());
        connectorJobRepository.deleteByAgentId(agent.getId()); // dynamic AGENT jobs
        accessEvaluator.invalidateByAgent(agent.getId());
        mcpGrantService.revokeAllForAgent(agent.getId());
        // A soft delete: the row stays (every FK onto agents remains intact), and @SQLRestriction hides it from
        // all queries and joins. The bindings were already dropped by the unbind above; the webhook secret is NOT
        // touched — agents.webhook_auth_secret_id still references it through an FK.
        agent.setDeletedAt(LocalDateTime.now());

        log.info("Soft-deleted agent id={}", id);
    }

    private Agent ownedAgent(UUID id, UUID userId) {
        Agent agent = agentRepository.findById(id)
                .orElseThrow(() -> new NotFoundStatusException("Agent not found"));
        if (!agent.getUserId().equals(userId)) {
            throw new ForbiddenStatusException("Access denied");
        }
        return agent;
    }

    private AgentResponse detailResponse(Agent agent) {
        UUID id = agent.getId();
        var team = resolveTeam(agent.getAgenticTeamId());
        var skills = loadSkillSummaries(List.of(id)).getOrDefault(id, List.of());
        var llms = agentLlmService.listForAgents(List.of(agent)).getOrDefault(id, List.of());
        return AgentResponse.from(agent, team, skills, llms);
    }

    /** The PATCH convention: a field that arrived blank was sent to be erased. */
    private static String cleared(String value) {
        return value.isBlank() ? null : value;
    }

    private AgenticTeam resolveTeam(UUID agenticTeamId) {
        if (agenticTeamId == null) {
            return null;
        }
        return agenticTeamRepository.findById(agenticTeamId).orElse(null);
    }

    /**
     * Moving the brain to a transport we cannot push to leaves the agent's channels answering nobody:
     * the chat still takes messages, the trigger still fires, and the reply never comes because there is
     * no recipient. We refuse the move instead — closing someone's live chat as a side effect of an
     * edit would be worse than the refusal.
     */
    private void requireChannelsCanFollowTheType(Agent agent, AgentType type) {
        if (type == agent.getType() || agentDeliveryService.supportsPush(type)) {
            return;
        }
        if (!channelRepository.findByAgentIdAndDeletedAtIsNullOrderByCreatedAtDesc(agent.getId()).isEmpty()) {
            throw new BadRequestStatusException(
                    "Agent of type " + type + " receives no messages: close its channels before switching");
        }
    }

    /**
     * The address is vetted twice, and on purpose. Here, on the write, where a wrong url is a 400
     * in front of the person who typed it — shape only, plus the address when the url names one
     * outright, so saving a form does not depend on DNS. And again on every delivery, inside the
     * client's own name resolution ({@link ru.agimate.controlapi.service.http.PublicOnlyHttp}),
     * which is the check that decides what the socket may reach.
     */
    private void validateWebhookFields(AgentType type, String webhookUrl) {
        if (type == AgentType.WEBHOOK && (webhookUrl == null || webhookUrl.isBlank())) {
            throw new ValidationErrorStatusException("webhookUrl", "Webhook url is required when type is WEBHOOK");
        }
        if (webhookUrl == null || webhookUrl.isBlank()) {
            return;
        }
        try {
            publicOnlyHttp.requireSyntax(webhookUrl);
        } catch (TargetNotAllowedException e) {
            throw new ValidationErrorStatusException("webhookUrl", e.getMessage());
        }
    }

    /**
     * The webhook's auth header is stored envelope-encrypted in {@code secrets} (see
     * {@link #WEBHOOK_AUTH_SECRET_ENTITY}). The semantics repeats the former plaintext set:
     * {@code null} or blank clears it (the secrets row is deleted), anything else is a store/update.
     */
    private void applyWebhookAuthHeader(Agent agent, String header) {
        if (header == null || header.isBlank()) {
            if (agent.getWebhookAuthSecretId() != null) {
                UUID secretId = agent.getWebhookAuthSecretId();
                agent.setWebhookAuthSecretId(null);
                agentRepository.saveAndFlush(agent);
                secretRepository.deleteById(secretId);
            }
            return;
        }
        if (agent.getWebhookAuthSecretId() != null) {
            Secret secret = secretRepository.findById(agent.getWebhookAuthSecretId()).orElse(null);
            if (secret != null) {
                secretService.updateValue(secret, agent.getId(), header);
                return;
            }
        }
        Secret secret = secretService.storeValue(WEBHOOK_AUTH_SECRET_ENTITY, agent.getId(), header);
        agent.setWebhookAuthSecretId(secret.getId());
    }

    public record AgentCreateResult(Agent agent, AgenticTeam team, String plaintextKey) {}
}
