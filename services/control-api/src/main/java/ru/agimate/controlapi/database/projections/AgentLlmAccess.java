package ru.agimate.controlapi.database.projections;

import ru.agimate.controlapi.database.enums.LlmSource;

import java.util.UUID;

/**
 * The two agent columns the credentials resolver reads: the owner for the plan check and who pays
 * for the models. Loading the whole agent would pull its instruction text along.
 */
public record AgentLlmAccess(UUID userId, LlmSource llmSource) {
}
