package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageGroupResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanOverviewResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePurposeResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageToolResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsageWindowResponse;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.usage.UsageWindowService;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.PlanUsage;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.Row;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.WindowSum;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanDefinition;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsagePlanViewService: обзор плана по двум окнам")
class UsagePlanViewServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);
    private static final LocalDateTime FIVE_ANCHOR = NOW.minusHours(2);
    private static final LocalDateTime WEEK_ANCHOR = NOW.minusDays(3);
    private static final LocalDateTime FIVE_RESET = FIVE_ANCHOR.plusHours(5);
    private static final LocalDateTime WEEK_RESET = WEEK_ANCHOR.plusDays(7);

    @Mock
    private UsagePlanService usagePlanService;
    @Mock
    private PlanTotalsService planTotalsService;
    @Mock
    private UsageWindowService windowService;

    private UsagePlanViewService service;

    @BeforeEach
    void setUp() {
        service = new UsagePlanViewService(usagePlanService, planTotalsService, windowService,
                Clock.fixed(NOW.toInstant(UTC), UTC));
        when(windowService.states(USER_ID, NOW)).thenReturn(Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowState(FIVE_ANCHOR, FIVE_RESET, true),
                UsageWindowKind.WEEK, new WindowState(WEEK_ANCHOR, WEEK_RESET, true)));
    }

    private void givenPlan(boolean assigned, String fiveHours, String week,
                           List<UsagePlanLimit> caps) {
        givenPlan(assigned, "pro", "Pro", fiveHours, week, caps);
    }

    private void givenPlan(boolean assigned, String code, String name, String fiveHours,
                           String week, List<UsagePlanLimit> caps) {
        UsagePlan plan = UsagePlan.builder().id(PLAN_ID).code(code).name(name).build();
        when(usagePlanService.definition(USER_ID)).thenReturn(new PlanDefinition(plan, assigned,
                new PlanLimits(new BigDecimal(fiveHours), new BigDecimal(week)), caps));
    }

    private void givenTotals(PlanUsage usage) {
        when(planTotalsService.totals(USER_ID)).thenReturn(usage);
    }

    private static UsagePlanLimit cap(UsageWindowKind window, String points, UsageResource resource,
                                      String modelPurpose, String connectorCode, String toolName) {
        return UsagePlanLimit.builder()
                .planId(PLAN_ID)
                .window(window)
                .limitPoints(new BigDecimal(points))
                .resource(resource)
                .modelPurpose(modelPurpose)
                .connectorCode(connectorCode)
                .toolName(toolName)
                .build();
    }

    private static Row llm(String modelPurpose, String points5h, long calls5h,
                           String pointsWeek, long callsWeek) {
        return new Row(new SliceKey(UsageResource.LLM, modelPurpose, null, null),
                new BigDecimal(points5h), calls5h, new BigDecimal(pointsWeek), callsWeek);
    }

    private static Row tool(String connectorCode, String toolName, String points5h, long calls5h,
                            String pointsWeek, long callsWeek) {
        return new Row(new SliceKey(UsageResource.TOOL, null, connectorCode, toolName),
                new BigDecimal(points5h), calls5h, new BigDecimal(pointsWeek), callsWeek);
    }

    private static PlanUsage usage(Row... rows) {
        List<Row> list = List.of(rows);
        return new PlanUsage(Map.of(
                UsageWindowKind.FIVE_HOURS, sum(list, UsageWindowKind.FIVE_HOURS),
                UsageWindowKind.WEEK, sum(list, UsageWindowKind.WEEK)), list);
    }

    private static WindowSum sum(List<Row> rows, UsageWindowKind window) {
        BigDecimal points = BigDecimal.ZERO;
        long calls = 0;
        for (Row row : rows) {
            points = points.add(row.points(window));
            calls += row.calls(window);
        }
        return new WindowSum(points, calls);
    }

    private static UsageWindowResponse window(UsagePlanOverviewResponse overview,
                                              UsageWindowKind window) {
        return overview.windows().stream()
                .filter(row -> row.window() == window)
                .findFirst()
                .orElseThrow();
    }

    private static UsagePurposeResponse purpose(UsageWindowResponse window, LlmPurpose purpose) {
        return window.purposes().stream()
                .filter(row -> row.purpose() == purpose)
                .findFirst()
                .orElseThrow();
    }

    private static UsageToolResponse tool(UsageWindowResponse window, String toolName) {
        return window.tools().stream()
                .filter(row -> toolName.equals(row.toolName()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    @DisplayName("проценты считаются от лимита, от потребления и от потолка")
    void percentagesUseLimitSpendAndCap() {
        givenPlan(true, "250", "5000", List.of(cap(UsageWindowKind.FIVE_HOURS, "100",
                UsageResource.LLM, "CHAT", null, null)));
        givenTotals(usage(
                llm("CHAT", "59", 214, "59", 214),
                tool("web", "web_search", "31", 10, "31", 10)));

        UsagePurposeResponse chat = purpose(window(service.overview(USER_ID),
                UsageWindowKind.FIVE_HOURS), LlmPurpose.CHAT);

        assertEquals(new BigDecimal("59"), chat.points());
        assertEquals(214, chat.calls());
        assertEquals(new BigDecimal("23.60"), chat.percentOfLimit());
        assertEquals(new BigDecimal("65.56"), chat.percentOfSpend());
        assertEquals(new BigDecimal("100"), chat.capPoints());
        assertEquals(new BigDecimal("59.00"), chat.percentOfCap());
    }

    @Test
    @DisplayName("потолка нет — capPoints и percentOfCap null, а не ноль")
    void noCapMeansNulls() {
        givenPlan(true, "250", "5000", List.of());
        givenTotals(usage(llm("CHAT", "59", 214, "59", 214)));

        UsagePurposeResponse chat = purpose(window(service.overview(USER_ID),
                UsageWindowKind.FIVE_HOURS), LlmPurpose.CHAT);

        assertNull(chat.capPoints());
        assertNull(chat.percentOfCap());
    }

    @Test
    @DisplayName("usedPoints = 0 — оба процента 0, деления на ноль нет")
    void zeroSpendGivesZeroPercentages() {
        givenPlan(true, "250", "5000", List.of(cap(UsageWindowKind.FIVE_HOURS, "60",
                UsageResource.TOOL, null, null, null)));
        givenTotals(usage());

        UsageWindowResponse five = window(service.overview(USER_ID), UsageWindowKind.FIVE_HOURS);

        assertEquals(0, five.usedPoints().signum());
        assertEquals(new BigDecimal("0.00"), five.percentOfLimit());
        assertEquals(new BigDecimal("250"), five.remainingPoints());
        assertTrue(five.purposes().isEmpty());
        assertTrue(five.tools().isEmpty());
        UsageGroupResponse group = five.groups().get(0);
        assertEquals(0, group.points().signum());
        assertEquals(new BigDecimal("0.00"), group.percentOfLimit());
        assertEquals(new BigDecimal("0.00"), group.percentOfCap());
    }

    @Test
    @DisplayName("перерасход — remainingPoints отрицателен, percentOfLimit больше 100")
    void overspendIsNotClamped() {
        givenPlan(true, "200", "5000", List.of());
        givenTotals(usage(llm("CHAT", "250", 500, "250", 500)));

        UsageWindowResponse five = window(service.overview(USER_ID), UsageWindowKind.FIVE_HOURS);

        assertEquals(new BigDecimal("-50"), five.remainingPoints());
        assertEquals(new BigDecimal("125.00"), five.percentOfLimit());
    }

    @Test
    @DisplayName("строка без назначения попадает в purposes с purpose == null")
    void rowWithoutPurposeFallsIntoOther() {
        givenPlan(true, "250", "5000", List.of());
        givenTotals(usage(llm(null, "10", 3, "10", 3)));

        UsageWindowResponse five = window(service.overview(USER_ID), UsageWindowKind.FIVE_HOURS);

        assertEquals(1, five.purposes().size());
        assertNull(five.purposes().get(0).purpose());
    }

    @Test
    @DisplayName("строка TOOL без имени инструмента попадает в tools с null-именами и своими очками")
    void toolWithoutNameFallsIntoOther() {
        givenPlan(true, "250", "5000", List.of());
        givenTotals(usage(tool(null, null, "7", 2, "7", 2)));

        UsageWindowResponse five = window(service.overview(USER_ID), UsageWindowKind.FIVE_HOURS);

        assertEquals(1, five.tools().size());
        UsageToolResponse tool = five.tools().get(0);
        assertNull(tool.connectorCode());
        assertNull(tool.toolName());
        assertEquals(new BigDecimal("7"), tool.points());
        assertEquals(2, tool.calls());
        assertEquals(new BigDecimal("100.00"), tool.percentOfSpend());
    }

    @Test
    @DisplayName("groups несёт потолок TOOL с суммой всех инструментов; потолок инструмента в groups не попадает")
    void groupCapSumsEveryToolAndToolCapStaysOut() {
        givenPlan(true, "5000", "5000", List.of(
                cap(UsageWindowKind.WEEK, "1500", UsageResource.TOOL, null, null, null),
                cap(UsageWindowKind.WEEK, "800", UsageResource.TOOL, null, "web", "web_search")));
        givenTotals(usage(
                tool("web", "web_search", "500", 500, "500", 500),
                tool("other", "other_tool", "100", 10, "100", 10)));

        UsageWindowResponse week = window(service.overview(USER_ID), UsageWindowKind.WEEK);

        assertEquals(1, week.groups().size());
        UsageGroupResponse group = week.groups().get(0);
        assertEquals(UsageResource.TOOL, group.resource());
        assertEquals(0, group.points().compareTo(new BigDecimal("600")));
        assertEquals(0, group.capPoints().compareTo(new BigDecimal("1500")));

        assertNull(tool(week, "other_tool").capPoints());
        assertEquals(new BigDecimal("800"), tool(week, "web_search").capPoints());
        assertEquals(new BigDecimal("62.50"), tool(week, "web_search").percentOfCap());
    }

    @Test
    @DisplayName("начало окна — якорь и момент сброса в ответе")
    void windowStartIsAnchorAndResetMomentIsReturned() {
        givenPlan(false, "250", "5000", List.of());
        givenTotals(usage());

        UsagePlanOverviewResponse overview = service.overview(USER_ID);

        assertEquals(List.of(UsageWindowKind.FIVE_HOURS, UsageWindowKind.WEEK),
                overview.windows().stream().map(UsageWindowResponse::window).toList());
        UsageWindowResponse five = window(overview, UsageWindowKind.FIVE_HOURS);
        assertEquals(FIVE_ANCHOR, five.windowStart());
        assertEquals(FIVE_RESET, five.resetAt());
        UsageWindowResponse week = window(overview, UsageWindowKind.WEEK);
        assertEquals(WEEK_ANCHOR, week.windowStart());
        assertEquals(WEEK_RESET, week.resetAt());
    }

    @Test
    @DisplayName("истёкшее или отсутствующее окно — без начала и момента")
    void inactiveWindowHasNoBounds() {
        givenPlan(false, "250", "5000", List.of());
        givenTotals(usage());
        when(windowService.states(USER_ID, NOW)).thenReturn(Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowState(FIVE_ANCHOR, FIVE_RESET, true),
                UsageWindowKind.WEEK, new WindowState(WEEK_ANCHOR, WEEK_RESET, false)));

        UsageWindowResponse week = window(service.overview(USER_ID), UsageWindowKind.WEEK);

        assertNull(week.windowStart());
        assertNull(week.resetAt());
    }

    @Test
    @DisplayName("план не назначен — source FREE")
    void unassignedPlanIsFree() {
        givenPlan(false, "free", "Free", "250", "5000", List.of());
        givenTotals(usage());

        UsagePlanOverviewResponse overview = service.overview(USER_ID);

        assertEquals("free", overview.plan().code());
        assertEquals("Free", overview.plan().name());
        assertEquals("FREE", overview.plan().source());
    }
}
