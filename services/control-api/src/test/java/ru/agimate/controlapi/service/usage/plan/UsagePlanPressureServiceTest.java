package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanPressureResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanPressureUserResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageWindowPressureResponse;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.projections.PlanUserPeakRow;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsagePlanPressureService: давление на лимиты плана")
class UsagePlanPressureServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 1, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 12, 10, 12, 0);
    private static final UUID FREE_ID = UUID.randomUUID();
    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final UUID USER_A = UUID.randomUUID();
    private static final UUID USER_B = UUID.randomUUID();

    @Mock
    private UsagePlanService usagePlanService;
    @Mock
    private UsageQueryRepository queryRepository;

    private UsagePlanPressureService service;

    @BeforeEach
    void setUp() {
        service = new UsagePlanPressureService(usagePlanService, queryRepository,
                Clock.fixed(NOW, UTC));
    }

    @Test
    @DisplayName("пик, равный лимиту, считается исчерпанным")
    void exhaustionAtLimit() {
        givenPlan();

        UsageWindowPressureResponse fiveHours = response().fiveHours();

        assertEquals(1, fiveHours.exhaustedUsers());
        assertEquals(0, fiveHours.exhaustedShare().compareTo(new BigDecimal("50.00")));
    }

    @Test
    @DisplayName("недельное окно сравнивается со своим лимитом")
    void weekExhaustion() {
        givenPlan();

        assertEquals(1, response().week().exhaustedUsers());
    }

    @Test
    @DisplayName("распределение пиков считается по всем активным пользователям")
    void distribution() {
        givenPlan();

        assertEquals(2, response().fiveHours().peaks().users());
        assertEquals(0, response().fiveHours().peaks().p50().compareTo(new BigDecimal("4")));
        assertEquals(0, response().fiveHours().peaks().max().compareTo(new BigDecimal("5")));
    }

    @Test
    @DisplayName("строки пользователей сохраняют порядок запроса")
    void users() {
        givenPlan();

        assertEquals(List.of(USER_A, USER_B), response().users().stream()
                .map(UsagePlanPressureUserResponse::userId).toList());
    }

    @Test
    @DisplayName("план без трат — нули и доля 0.00")
    void emptyPlan() {
        givenPlan(List.of());

        UsagePlanPressureResponse response = response();

        assertEquals(0, response.fiveHours().exhaustedUsers());
        assertEquals(0, response.fiveHours().exhaustedShare().compareTo(new BigDecimal("0.00")));
        assertEquals(0, response.fiveHours().peaks().users());
        assertEquals(0, response.week().exhaustedUsers());
        assertEquals(0, response.week().exhaustedShare().compareTo(new BigDecimal("0.00")));
        assertTrue(response.users().isEmpty());
    }

    @Test
    @DisplayName("период длиннее 92 суток — 400")
    void periodTooLong() {
        assertThrows(BadRequestStatusException.class,
                () -> service.pressure(PLAN_ID, TO.minusDays(93), TO));
    }

    @Test
    @DisplayName("неизвестный план — 404")
    void unknownPlan() {
        when(usagePlanService.view(PLAN_ID)).thenThrow(new NotFoundStatusException("Plan not found"));

        assertThrows(NotFoundStatusException.class, () -> service.pressure(PLAN_ID, null, null));
    }

    @Test
    @DisplayName("скан начинается за неделю до периода")
    void scanStart() {
        givenPlan();

        service.pressure(PLAN_ID, FROM, TO);

        verify(queryRepository).planUserPeaks(PLAN_ID, FREE_ID, FROM, FROM.minusDays(7), TO);
    }

    private UsagePlanPressureResponse response() {
        return service.pressure(PLAN_ID, FROM, TO);
    }

    private void givenPlan() {
        givenPlan(List.of(
                new PlanUserPeakRow(USER_A, new BigDecimal("5"), new BigDecimal("99"),
                        new BigDecimal("12"), 3),
                new PlanUserPeakRow(USER_B, new BigDecimal("4"), new BigDecimal("100"),
                        new BigDecimal("9"), 2)));
    }

    private void givenPlan(List<PlanUserPeakRow> rows) {
        when(usagePlanService.view(PLAN_ID)).thenReturn(new PlanView(
                plan(PLAN_ID, "pro", "Pro"), new PlanLimits(new BigDecimal("5"),
                new BigDecimal("100")), List.of(), 3));
        when(usagePlanService.freePlan()).thenReturn(plan(FREE_ID, "free", "Free"));
        when(queryRepository.planUserPeaks(PLAN_ID, FREE_ID, FROM, FROM.minusDays(7), TO))
                .thenReturn(rows);
    }

    private static UsagePlan plan(UUID id, String code, String name) {
        return UsagePlan.builder().id(id).code(code).name(name).build();
    }
}
