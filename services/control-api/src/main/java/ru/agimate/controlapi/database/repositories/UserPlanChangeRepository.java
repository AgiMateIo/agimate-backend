package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.UserPlanChange;
import ru.agimate.controlapi.database.enums.PlanChangeCause;

import java.util.UUID;

@Repository
public interface UserPlanChangeRepository extends JpaRepository<UserPlanChange, UUID> {

    boolean existsByUserIdAndCause(UUID userId, PlanChangeCause cause);

    @Query("select count(c) > 0 from UserPlanChange c "
            + "where c.fromPlanId = :planId or c.toPlanId = :planId")
    boolean existsByPlanId(@Param("planId") UUID planId);
}
