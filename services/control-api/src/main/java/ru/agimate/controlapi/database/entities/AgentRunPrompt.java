package ru.agimate.controlapi.database.entities;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import ru.agimate.common.persistence.BaseEntity;

import java.util.UUID;

/**
 * Snapshot of a run's starting prompt: the message list exactly as it went into the first LLM call.
 * Kept out of {@link AgentRun} because it averages tens of kilobytes in TOAST and is read only by the
 * prompt screens, while every run load on the hot path (SaveMessage, SaveTurn, tool calls, steering)
 * would detoast it otherwise. One row per run, written once (first-write-wins).
 */
@Entity
@Table(name = "agent_run_prompts")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentRunPrompt extends BaseEntity {

    @Id
    @Column(name = "run_id", updatable = false, nullable = false)
    private UUID runId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "prompt", nullable = false, columnDefinition = "JSONB")
    private JsonNode prompt;
}
