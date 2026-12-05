package ru.agimate.controlapi.database.repositories;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.LlmModelDefaults;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface LlmModelDefaultsRepository extends JpaRepository<LlmModelDefaults, UUID> {

    List<LlmModelDefaults> findByModelIn(Collection<String> models);

    Optional<LlmModelDefaults> findByModel(String model);

    /** The admin listing; an empty filter matches every row. */
    Page<LlmModelDefaults> findAllByModelContainingIgnoreCase(String model, Pageable pageable);
}
