package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UserUsagePlan;
import ru.agimate.controlapi.database.projections.PlanAssignmentCountProjection;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserUsagePlanRepository extends JpaRepository<UserUsagePlan, UUID> {

    Optional<UserUsagePlan> findByUserId(UUID userId);

    long countByPlanId(UUID planId);

    @Query("""
            SELECT u.planId AS planId, COUNT(u) AS planCount
            FROM UserUsagePlan u
            WHERE u.planId IN :planIds
            GROUP BY u.planId
            """)
    List<PlanAssignmentCountProjection> countByPlanIdIn(@Param("planIds") Collection<UUID> planIds);
}
