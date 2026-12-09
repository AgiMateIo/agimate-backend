package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanAnalyticsResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePurposeSpendResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageToolSpendResponse;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.projections.PlanPurposeSpendRow;
import ru.agimate.controlapi.database.projections.PlanToolSpendRow;
import ru.agimate.controlapi.database.projections.PlanUserSpendRow;
import ru.agimate.controlapi.database.repositories.UsageQueryRepository;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanView;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsagePlanAnalyticsService: аналитика планов по журналу")
class UsagePlanAnalyticsServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
    private static final UUID FREE_ID = UUID.randomUUID();
    private static final UUID PRO_ID = UUID.randomUUID();
    private static final UUID EMPTY_ID = UUID.randomUUID();
    private static final UUID USER_A = UUID.randomUUID();
    private static final UUID USER_B = UUID.randomUUID();
    private static final UUID USER_C = UUID.randomUUID();

    @Mock
    private UsagePlanService usagePlanService;
    @Mock
    private UsageQueryRepository queryRepository;

    private UsagePlanAnalyticsService service;

    @BeforeEach
    void setUp() {
        service = new UsagePlanAnalyticsService(usagePlanService, queryRepository,
                Clock.fixed(NOW, UTC));
    }

    private void givenJournal() {
        when(usagePlanService.freePlan()).thenReturn(plan(FREE_ID, "free"));
        when(usagePlanService.list()).thenReturn(List.of(
                view(EMPTY_ID, "empty", 1),
                view(FREE_ID, "free", 0),
                view(PRO_ID, "pro", 3)));
        when(queryRepository.planUserSpend(any(), any(), any())).thenReturn(List.of(
                userRow(FREE_ID, USER_A, "5", 2, "1", 3),
                userRow(FREE_ID, USER_B, "0", 0, "2", 4),
                userRow(PRO_ID, USER_C, "10", 4, "0", 0)));
        when(queryRepository.planPurposeSpend(any(), any(), any())).thenReturn(List.of(
                purposeRow(FREE_ID, "CHAT", "5", 2),
                purposeRow(PRO_ID, "IMAGE", "10", 4),
                purposeRow(PRO_ID, "UNKNOWN", "1", 1)));
        when(queryRepository.planToolSpend(any(), any(), any())).thenReturn(List.of(
                toolRow(PRO_ID, "web", "web_search", "4", 1)));
    }

    @Test
    @DisplayName("активен только пользователь с платформенными тратами")
    void activeUsers() {
        givenJournal();

        UsagePlanAnalyticsResponse free = responseOf("free");

        assertEquals(0, free.assignedUsers());
        assertEquals(1, free.activeUsers());
        assertEquals(0, free.points().compareTo(new BigDecimal("5")));
        assertEquals(2, free.calls());
        assertEquals(0, free.byokPoints().compareTo(new BigDecimal("3")));
        assertEquals(7, free.byokCalls());
        assertEquals(1, free.perUser().users());
        assertEquals(0, free.perUser().mean().compareTo(new BigDecimal("5")));
    }

    @Test
    @DisplayName("назначения считаются у плана, а не у free")
    void assignments() {
        givenJournal();

        assertEquals(3, responseOf("pro").assignedUsers());
    }

    @Test
    @DisplayName("неизвестное назначение остаётся null, известное — перечислением")
    void purposes() {
        givenJournal();

        List<UsagePurposeSpendResponse> purposes = responseOf("pro").purposes();

        assertEquals(LlmPurpose.IMAGE, purposes.getFirst().purpose());
        assertNull(purposes.getLast().purpose());
    }

    @Test
    @DisplayName("инструменты плана сохраняют поля и порядок строк журнала")
    void tools() {
        givenJournal();

        List<UsageToolSpendResponse> tools = responseOf("pro").tools();

        assertEquals(1, tools.size());
        assertEquals("web", tools.getFirst().connectorCode());
        assertEquals("web_search", tools.getFirst().toolName());
        assertEquals(0, tools.getFirst().points().compareTo(new BigDecimal("4")));
        assertEquals(1, tools.getFirst().calls());
    }

    @Test
    @DisplayName("план без трат остаётся в ответе с нулями")
    void emptyPlan() {
        givenJournal();

        UsagePlanAnalyticsResponse empty = responseOf("empty");

        assertEquals(0, empty.activeUsers());
        assertEquals(0, empty.perUser().users());
        assertTrue(empty.purposes().isEmpty());
        assertTrue(empty.tools().isEmpty());
    }

    @Test
    @DisplayName("порядок планов из list() сохраняется")
    void listOrderPreserved() {
        givenJournal();

        List<String> codes = service.analytics(null, null).plans().stream()
                .map(UsagePlanAnalyticsResponse::code)
                .toList();

        assertEquals(List.of("empty", "free", "pro"), codes);
    }

    @Test
    @DisplayName("умолчание периода — последние 30 суток по часам приложения")
    void defaultPeriod() {
        givenJournal();

        var response = service.analytics(null, null);

        assertEquals(LocalDateTime.of(2026, 11, 10, 12, 0), response.from());
        assertEquals(LocalDateTime.of(2026, 12, 10, 12, 0), response.to());
        verify(queryRepository).planUserSpend(response.from(), response.to(), FREE_ID);
    }

    @Test
    @DisplayName("период длиннее 366 суток — 400")
    void periodTooLong() {
        LocalDateTime now = LocalDateTime.ofInstant(NOW, UTC);

        assertThrows(BadRequestStatusException.class,
                () -> service.analytics(now.minusDays(367), now));
    }

    private UsagePlanAnalyticsResponse responseOf(String code) {
        return service.analytics(null, null).plans().stream()
                .filter(entry -> entry.code().equals(code))
                .findFirst()
                .orElseThrow();
    }

    private static UsagePlan plan(UUID id, String code) {
        return UsagePlan.builder().id(id).code(code).name(code).build();
    }

    private static PlanView view(UUID id, String code, long assignments) {
        return new PlanView(plan(id, code), new PlanLimits(BigDecimal.ZERO, BigDecimal.ZERO),
                List.of(), assignments);
    }

    private static PlanUserSpendRow userRow(UUID planId, UUID userId, String platformPoints,
                                            long platformCalls, String byokPoints, long byokCalls) {
        return new PlanUserSpendRow(planId, userId, new BigDecimal(platformPoints), platformCalls,
                new BigDecimal(byokPoints), byokCalls);
    }

    private static PlanPurposeSpendRow purposeRow(UUID planId, String purpose, String points,
                                                  long calls) {
        return new PlanPurposeSpendRow(planId, purpose, new BigDecimal(points), calls);
    }

    private static PlanToolSpendRow toolRow(UUID planId, String connectorCode, String toolName,
                                            String points, long calls) {
        return new PlanToolSpendRow(planId, connectorCode, toolName, new BigDecimal(points),
                calls);
    }
}
