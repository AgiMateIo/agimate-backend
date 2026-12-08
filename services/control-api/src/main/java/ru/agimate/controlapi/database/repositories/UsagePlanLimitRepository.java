package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface UsagePlanLimitRepository extends JpaRepository<UsagePlanLimit, UUID> {

    List<UsagePlanLimit> findAllByPlanId(UUID planId);

    List<UsagePlanLimit> findAllByPlanIdIn(Collection<UUID> planIds);

    /**
     * A bulk delete rather than a derived one: a derived delete runs at flush time, after the
     * inserts of the replacement set, and collides with {@code uq_usage_plan_limits_key}.
     */
    @Modifying
    @Query("DELETE FROM UsagePlanLimit l WHERE l.planId = :planId")
    void deleteAllByPlanId(@Param("planId") UUID planId);
}
