package ru.agimate.controlapi.database.repositories;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.LlmProviderModel;
import ru.agimate.controlapi.database.projections.LlmModelRow;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface LlmProviderModelRepository extends JpaRepository<LlmProviderModel, UUID> {

    List<LlmProviderModel> findAllByLlmProviderIdOrderByModel(UUID providerId);

    /** One batch read for a resolution chain, without the heavy raw metadata and price columns. */
    @Query("""
            SELECT new ru.agimate.controlapi.database.projections.LlmModelRow(
                m.llmProviderId, m.model, m.status, m.inputModalities, m.outputModalities,
                m.maxOutputTokens, m.contextWindow, m.supportedParameters, m.extraBody)
            FROM LlmProviderModel m
            WHERE m.llmProviderId IN :providerIds AND m.model IN :models
            """)
    List<LlmModelRow> findRowsForCandidates(@Param("providerIds") Collection<UUID> providerIds,
                                            @Param("models") Collection<String> models);

    /** The admin price sheet's page; an empty filter matches every model of the providers. */
    Page<LlmProviderModel> findAllByLlmProviderIdInAndModelContainingIgnoreCase(
            Collection<UUID> providerIds, String model, Pageable pageable);

    Optional<LlmProviderModel> findByLlmProviderIdAndModel(UUID providerId, String model);
}
