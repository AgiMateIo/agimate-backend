package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UserUsagePlan;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserUsagePlanRepository extends JpaRepository<UserUsagePlan, UUID> {

    Optional<UserUsagePlan> findByUserId(UUID userId);

    long countByPlanId(UUID planId);
}
