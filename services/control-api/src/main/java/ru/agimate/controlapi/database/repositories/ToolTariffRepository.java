package ru.agimate.controlapi.database.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import ru.agimate.controlapi.database.entities.ToolTariff;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface ToolTariffRepository extends JpaRepository<ToolTariff, UUID> {

    Optional<ToolTariff> findByConnectorCodeAndToolName(String connectorCode, String toolName);
}
