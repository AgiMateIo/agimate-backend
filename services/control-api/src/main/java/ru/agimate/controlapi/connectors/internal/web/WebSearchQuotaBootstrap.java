package ru.agimate.controlapi.connectors.internal.web;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.repositories.UsageQuotaRepository;
import ru.agimate.controlapi.service.usage.ToolPrice;
import ru.agimate.controlapi.service.usage.ToolPricer;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Turns the operator's daily search cap into a resource quota: the platform pays for the search key,
 * so {@code web_search} is the one billable tool with a per-user ceiling.
 *
 * <p>The existing {@link WebProperties.Search#getDailyLimitPerUser()} stays the source of the number;
 * the quota is the shape the central usage gate understands. The row is created once and never
 * overwritten — an operator who edited the quota by hand keeps their value.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebSearchQuotaBootstrap {

    private static final String CONNECTOR_CODE = WebConnectorService.CONNECTOR_CODE;
    private static final String TOOL_NAME = WebToolService.SEARCH_TOOL;

    private final UsageQuotaRepository quotaRepository;
    private final ToolPricer toolPricer;
    private final WebProperties webProperties;

    /**
     * Runs after {@code ToolTariffBootstrap} ({@code @Order(1)}): on a fresh install the price exists
     * only in the seed file until that listener persists it, and a missing price would skip the quota
     * until the next restart — an unmetered money path.
     */
    @Order(2)
    @EventListener(ApplicationReadyEvent.class)
    public void bootstrap() {
        bootstrap(webProperties.getSearch().getDailyLimitPerUser());
    }

    // Package-private so a test can pin the limit without binding configuration properties.
    void bootstrap(int dailyLimitPerUser) {
        ToolPrice price = toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME);
        // A fraction of a point cannot be spent, so round down: never grant more than the price allows.
        long limitAmount = price.points().toBigDecimal()
                .multiply(BigDecimal.valueOf(dailyLimitPerUser))
                .setScale(0, RoundingMode.DOWN)
                .longValueExact();
        if (limitAmount <= 0) {
            if (dailyLimitPerUser == 0) {
                // The documented "no limit" setting: no quota is the intended outcome, not a fault.
                log.warn("Web search quota is not created: daily limit is 0 (no limit configured)");
            } else {
                // A zero limit would block search forever, so the missing quota is the safer failure.
                log.error("Web search quota is not created: {} points per call × {} per day = {} points",
                        price.points().toBigDecimal(), dailyLimitPerUser, limitAmount);
            }
            return;
        }
        boolean exists = quotaRepository.existsByResourceAndConnectorCodeAndToolNameAndWindowAndMetric(
                UsageResource.TOOL, CONNECTOR_CODE, TOOL_NAME, SlidingWindow.DAY, QuotaMetric.POINTS);
        if (exists) {
            return;
        }
        UsageQuota quota = UsageQuota.builder()
                .resource(UsageResource.TOOL)
                .connectorCode(CONNECTOR_CODE)
                .toolName(TOOL_NAME)
                .metric(QuotaMetric.POINTS)
                .window(SlidingWindow.DAY)
                .limitAmount(limitAmount)
                .build();
        try {
            quotaRepository.save(quota);
            log.info("Web search quota created: {} points/day", limitAmount);
        } catch (DataIntegrityViolationException e) {
            // Two cold-start replicas can both see no row and both insert; the loser violates
            // uq_usage_quotas_key. The winner's row is exactly the quota this call wanted, so the
            // conflict is success — and it must not fail ApplicationReadyEvent.
            log.debug("Web search quota was created concurrently by another instance");
        }
    }
}
