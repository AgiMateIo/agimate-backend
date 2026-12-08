package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UsagePlan;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface UsagePlanRepository extends JpaRepository<UsagePlan, UUID> {

    Optional<UsagePlan> findByCode(String code);

    boolean existsByCode(String code);
}
