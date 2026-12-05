package ru.agimate.controlapi.service.usage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.database.entities.ToolTariff;
import ru.agimate.controlapi.database.enums.PriceOrigin;
import ru.agimate.controlapi.database.repositories.ToolTariffRepository;
import ru.agimate.controlapi.service.seed.SeedYaml;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Seeding of tool prices from {@code seed/tool-tariffs.yaml}. The table is the single source of
 * billing: a tool with a row is charged that price, a tool without one is free — so a missing row is
 * a deliberate «free», not a fault.
 *
 * <p>A row is re-applied on every start unless its price was entered by hand ({@link PriceOrigin#MANUAL}),
 * mirroring {@code LlmModelDefaultsBootstrap}; a row absent from the file is left alone.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ToolTariffBootstrap {

    static final String SEED_PATH = "seed/tool-tariffs.yaml";

    /** One retry is enough: after a unique violation the winner's row is visible, so the retry updates. */
    private static final int MAX_ATTEMPTS = 2;

    private final ToolTariffRepository tariffRepository;

    @Order(1)
    @EventListener(ApplicationReadyEvent.class)
    public void bootstrap() {
        bootstrap(loadSeed());
    }

    // Package-private so a test can drive a fixture without touching the shipped snapshot.
    void bootstrap(List<ToolTariffSeedEntry> seed) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                seedOnce(seed);
                return;
            } catch (DataIntegrityViolationException e) {
                // Two replicas can both see no row on a cold start and both insert; the loser dies on
                // uq_tool_tariffs_key. The winner's row is visible after the violation, so a re-read
                // turns the insert into the usual update-or-MANUAL branch. There is no enclosing
                // transaction here, so the failed save's own transaction is already rolled back.
                if (attempt == MAX_ATTEMPTS) {
                    throw e;
                }
                log.debug("Tool tariff seed hit a concurrent insert, retrying: {}", e.getMessage());
            }
        }
    }

    private void seedOnce(List<ToolTariffSeedEntry> seed) {
        Map<ToolTariffKey, ToolTariff> existing = tariffRepository.findAll().stream()
                .collect(Collectors.toMap(ToolTariffKey::of, Function.identity(), (a, b) -> a));

        List<ToolTariff> changed = new ArrayList<>();
        for (ToolTariffSeedEntry entry : seed) {
            ToolTariff row = existing.get(new ToolTariffKey(entry.connectorCode(), entry.toolName()));
            if (row == null) {
                changed.add(ToolTariff.builder()
                        .connectorCode(entry.connectorCode())
                        .toolName(entry.toolName())
                        .pointsPerCall(entry.pointsPerCall())
                        .priceOrigin(PriceOrigin.SEED)
                        .build());
            } else if (row.getPriceOrigin() != PriceOrigin.MANUAL
                    && row.getPointsPerCall().compareTo(entry.pointsPerCall()) != 0) {
                row.setPointsPerCall(entry.pointsPerCall());
                row.setPriceOrigin(PriceOrigin.SEED);
                changed.add(row);
            }
        }

        tariffRepository.saveAll(changed);
        log.info("Tool tariffs bootstrapped: {} seeded, {} written", seed.size(), changed.size());
    }

    static List<ToolTariffSeedEntry> loadSeed() {
        return loadSeed(SEED_PATH);
    }

    static List<ToolTariffSeedEntry> loadSeed(String path) {
        List<Map<?, ?>> raw = SeedYaml.entries(path, "tariffs");
        List<ToolTariffSeedEntry> entries = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Map<?, ?> map = raw.get(i);
            String position = path + ": tariffs[" + i + "]";
            String connectorCode = SeedYaml.requireText(map, "connector_code", position);
            String toolName = SeedYaml.requireText(map, "tool_name", position);
            BigDecimal points = SeedYaml.decimal(map, "points_per_call", position);
            if (points == null || points.signum() <= 0) {
                throw new IllegalStateException(position + ": points_per_call must be a positive number");
            }
            entries.add(new ToolTariffSeedEntry(connectorCode, toolName, points));
        }
        return List.copyOf(entries);
    }

    private record ToolTariffKey(String connectorCode, String toolName) {

        static ToolTariffKey of(ToolTariff tariff) {
            return new ToolTariffKey(tariff.getConnectorCode(), tariff.getToolName());
        }
    }
}

/** One entry of {@code seed/tool-tariffs.yaml}; {@code pointsPerCall} is already in points (cents). */
record ToolTariffSeedEntry(String connectorCode, String toolName, BigDecimal pointsPerCall) {
}
