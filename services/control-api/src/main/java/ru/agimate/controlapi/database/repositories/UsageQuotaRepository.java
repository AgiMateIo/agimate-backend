package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UsageQuota;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UsageQuotaRepository extends JpaRepository<UsageQuota, UUID> {

    List<UsageQuota> findAllByProviderId(UUID providerId);

    List<UsageQuota> findAllByProviderIdIn(Collection<UUID> providerIds);

    Optional<UsageQuota> findByIdAndProviderId(UUID id, UUID providerId);
}
