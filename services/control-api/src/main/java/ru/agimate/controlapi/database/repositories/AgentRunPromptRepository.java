package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.AgentRunPrompt;

import java.util.UUID;

@Repository
public interface AgentRunPromptRepository extends JpaRepository<AgentRunPrompt, UUID> {

    /**
     * First-write-wins snapshot insert: a replay or retry of SavePrompt skips the existing row
     * instead of failing. ON CONFLICT DO NOTHING keeps the transaction usable. Returns 1 if inserted,
     * 0 if the snapshot already existed.
     */
    @Modifying
    @Query(value = """
            INSERT INTO agent_run_prompts (run_id, prompt, created_at, updated_at)
            VALUES (:runId, CAST(:prompt AS jsonb), CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (run_id) DO NOTHING
            """, nativeQuery = true)
    int insertIgnoreConflict(@Param("runId") UUID runId, @Param("prompt") String prompt);
}
