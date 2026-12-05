package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.LlmQuota;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface LlmQuotaRepository extends JpaRepository<LlmQuota, UUID> {

    List<LlmQuota> findAllByLlmProviderId(UUID llmProviderId);

    List<LlmQuota> findAllByLlmProviderIdIn(Collection<UUID> llmProviderIds);

    Optional<LlmQuota> findByIdAndLlmProviderId(UUID id, UUID llmProviderId);

    boolean existsByLlmProviderIdAndSubjectKindAndWindow(UUID llmProviderId,
                                                         UsageSubjectKind subjectKind,
                                                         SlidingWindow window);

    /** A model-purpose quota: resource rows are not tied to a provider. */
    List<LlmQuota> findAllByResourceAndModelPurpose(UsageResource resource, String modelPurpose);

    /** Every resource quota — the admin's listing when no narrower scope is asked for. */
    List<LlmQuota> findAllByResourceIsNotNull();

    /** A connector-tool quota. */
    List<LlmQuota> findAllByResourceAndConnectorCodeAndToolName(UsageResource resource,
                                                                String connectorCode,
                                                                String toolName);

    /** Whether a resource quota of this exact shape already exists — the bootstrap must not duplicate it. */
    boolean existsByResourceAndConnectorCodeAndToolNameAndWindowAndMetric(UsageResource resource,
                                                                          String connectorCode,
                                                                          String toolName,
                                                                          SlidingWindow window,
                                                                          QuotaMetric metric);
}
