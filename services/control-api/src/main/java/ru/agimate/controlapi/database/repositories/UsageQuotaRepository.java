package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UsageQuotaRepository extends JpaRepository<UsageQuota, UUID> {

    List<UsageQuota> findAllByProviderId(UUID providerId);

    List<UsageQuota> findAllByProviderIdIn(Collection<UUID> providerIds);

    Optional<UsageQuota> findByIdAndProviderId(UUID id, UUID providerId);

    /** A model-purpose quota: resource rows are not tied to a provider. */
    List<UsageQuota> findAllByResourceAndModelPurpose(UsageResource resource, String modelPurpose);

    /** Every resource quota — the admin's listing when no narrower scope is asked for. */
    List<UsageQuota> findAllByResourceIsNotNull();

    /** A connector-tool quota. */
    List<UsageQuota> findAllByResourceAndConnectorCodeAndToolName(UsageResource resource,
                                                                  String connectorCode,
                                                                  String toolName);

    /** Whether a resource quota of this exact shape already exists — the bootstrap must not duplicate it. */
    boolean existsByResourceAndConnectorCodeAndToolNameAndWindowAndMetric(UsageResource resource,
                                                                          String connectorCode,
                                                                          String toolName,
                                                                          SlidingWindow window,
                                                                          QuotaMetric metric);
}
