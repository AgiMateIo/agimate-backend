package ru.agimate.controlapi.database.repositories;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.LlmProviderModel;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface LlmProviderModelRepository extends JpaRepository<LlmProviderModel, UUID> {

    List<LlmProviderModel> findAllByLlmProviderIdOrderByModel(UUID providerId);

    /** The admin price sheet's page; an empty filter matches every model of the providers. */
    Page<LlmProviderModel> findAllByLlmProviderIdInAndModelContainingIgnoreCase(
            Collection<UUID> providerIds, String model, Pageable pageable);

    Optional<LlmProviderModel> findByLlmProviderIdAndModel(UUID providerId, String model);
}
