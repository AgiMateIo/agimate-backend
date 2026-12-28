package ru.agimate.controlapi.service.dto.agent;

import java.util.UUID;

/** Explicit team change for an agent patch: a target team, or {@code null} to leave the current one. */
public record TeamChange(UUID teamId) {
}
