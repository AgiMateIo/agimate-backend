package ru.agimate.controlapi.controller.manage.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.AssignUsagePlanRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.CreateUsagePlanRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.PlanCapRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.PlanLimitsRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UpdateUsagePlanRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanAnalyticsListResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanPressureResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanResponse;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.usage.plan.UsagePlanAnalyticsService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanAssignmentService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanPressureService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanCreate;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanUpdate;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanView;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Роль проверяет security-цепочка по префиксу {@code /manage/admin} ({@code ManageAdminSectionTest}),
 * поэтому здесь остаётся только форма API: маппинг плана в ответ и связь тела с сервисом.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ManageAdminUsagePlansController: планы, назначения и аналитика")
class ManageAdminUsagePlansControllerTest {

    private static final UUID PLAN_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID OPERATOR_ID = UUID.randomUUID();
    private static final LocalDateTime FROM = LocalDateTime.of(2026, 11, 1, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 12, 1, 0, 0);

    @Mock
    private UsagePlanService usagePlanService;
    @Mock
    private UsagePlanAssignmentService planAssignmentService;
    @Mock
    private UsagePlanAnalyticsService analyticsService;
    @Mock
    private UsagePlanPressureService pressureService;

    private ManageAdminUsagePlansController controller;

    @BeforeEach
    void setUp() {
        controller = new ManageAdminUsagePlansController(usagePlanService, planAssignmentService,
                analyticsService, pressureService);
    }

    private static UsagePlan plan() {
        return UsagePlan.builder().id(PLAN_ID).code("pro").name("Pro")
                .inactivityDays(30).build();
    }

    private static UsagePlanLimit cap() {
        return UsagePlanLimit.builder().planId(PLAN_ID)
                .window(UsageWindowKind.FIVE_HOURS).limitPoints(new BigDecimal("100"))
                .resource(UsageResource.LLM).modelPurpose("CHAT").build();
    }

    private static PlanView view() {
        return new PlanView(plan(), new PlanLimits(new BigDecimal("1000"), new BigDecimal("5000")),
                List.of(cap()), 3);
    }

    private static PlanLimitsRequest limitsRequest() {
        return new PlanLimitsRequest(new BigDecimal("1000"), new BigDecimal("5000"));
    }

    private static PlanCapRequest capRequest() {
        return new PlanCapRequest(UsageWindowKind.FIVE_HOURS, new BigDecimal("100"),
                UsageResource.LLM, "CHAT", null, null);
    }

    @Test
    @DisplayName("список отдаёт лимиты, потолки и число назначений")
    void listsPlans() {
        when(usagePlanService.list()).thenReturn(List.of(view()));

        List<UsagePlanResponse> result = controller.list().getResponse();

        assertEquals(1, result.size());
        UsagePlanResponse plan = result.get(0);
        assertEquals(PLAN_ID, plan.id());
        assertEquals("pro", plan.code());
        assertEquals("Pro", plan.name());
        assertTrue(plan.enabled());
        assertEquals(new BigDecimal("1000"), plan.limits().fiveHours());
        assertEquals(new BigDecimal("5000"), plan.limits().week());
        assertEquals(1, plan.caps().size());
        assertEquals(UsageWindowKind.FIVE_HOURS, plan.caps().get(0).window());
        assertEquals(new BigDecimal("100"), plan.caps().get(0).limitPoints());
        assertEquals(UsageResource.LLM, plan.caps().get(0).resource());
        assertEquals("CHAT", plan.caps().get(0).modelPurpose());
        assertEquals(3, plan.assignments());
        assertEquals(30, plan.inactivityDays());
    }

    @Test
    @DisplayName("создание передаёт в сервис оба лимита и потолки и отдаёт план из сервиса")
    void createsPlan() {
        CreateUsagePlanRequest request = new CreateUsagePlanRequest("pro", "Pro", limitsRequest(),
                List.of(capRequest()), null);
        when(usagePlanService.create(any())).thenReturn(view());

        UsagePlanResponse created = controller.create(request).getResponse();

        ArgumentCaptor<PlanCreate> captor = ArgumentCaptor.forClass(PlanCreate.class);
        verify(usagePlanService).create(captor.capture());
        PlanCreate spec = captor.getValue();
        assertEquals("pro", spec.code());
        assertEquals("Pro", spec.name());
        assertEquals(new BigDecimal("1000"), spec.limits().fiveHours());
        assertEquals(new BigDecimal("5000"), spec.limits().week());
        assertEquals(1, spec.caps().size());
        assertEquals(UsageWindowKind.FIVE_HOURS, spec.caps().get(0).window());
        assertEquals(new BigDecimal("100"), spec.caps().get(0).limitPoints());
        assertEquals(UsageResource.LLM, spec.caps().get(0).resource());
        assertEquals("CHAT", spec.caps().get(0).modelPurpose());
        assertEquals(PLAN_ID, created.id());
    }

    @Test
    @DisplayName("порог неактивности доезжает из тела запроса в сервис")
    void passesInactivityDays() {
        CreateUsagePlanRequest request = new CreateUsagePlanRequest("pro", "Pro", limitsRequest(),
                List.of(), 30);
        when(usagePlanService.create(any())).thenReturn(view());

        controller.create(request);

        ArgumentCaptor<PlanCreate> captor = ArgumentCaptor.forClass(PlanCreate.class);
        verify(usagePlanService).create(captor.capture());
        assertEquals(30, captor.getValue().inactivityDays());
    }

    @Test
    @DisplayName("изменение передаёт в сервис имя, лимиты и потолки")
    void updatesPlan() {
        UpdateUsagePlanRequest request = new UpdateUsagePlanRequest("Pro", limitsRequest(),
                List.of(capRequest()), null, false);
        when(usagePlanService.update(eq(PLAN_ID), any())).thenReturn(view());

        controller.update(PLAN_ID, request);

        ArgumentCaptor<PlanUpdate> captor = ArgumentCaptor.forClass(PlanUpdate.class);
        verify(usagePlanService).update(eq(PLAN_ID), captor.capture());
        PlanUpdate spec = captor.getValue();
        assertEquals("Pro", spec.name());
        assertEquals(new BigDecimal("1000"), spec.limits().fiveHours());
        assertEquals(new BigDecimal("5000"), spec.limits().week());
        assertEquals(1, spec.caps().size());
        assertEquals(false, spec.enabled());
    }

    @Test
    @DisplayName("удаление отдаёт пустой ответ")
    void deletesPlan() {
        SuccessResponse<Void> result = controller.delete(PLAN_ID);

        verify(usagePlanService).delete(PLAN_ID);
        assertNull(result.getResponse());
    }

    @Test
    @DisplayName("404 сервиса пробрасывается")
    void propagatesNotFound() {
        when(usagePlanService.update(eq(PLAN_ID), any()))
                .thenThrow(new NotFoundStatusException("Plan not found"));

        assertThrows(NotFoundStatusException.class,
                () -> controller.update(PLAN_ID,
                        new UpdateUsagePlanRequest("Pro", limitsRequest(), List.of(), null, null)));
    }

    @Test
    @DisplayName("аналитика: параметры периода уходят в сервис без изменений")
    void analyticsPassesPeriod() {
        when(analyticsService.analytics(FROM, TO)).thenReturn(
                new UsagePlanAnalyticsListResponse(FROM, TO, List.of()));
        var response = controller.analytics(FROM, TO);
        assertEquals(FROM, response.getResponse().from());
        assertEquals(TO, response.getResponse().to());
        verify(analyticsService).analytics(FROM, TO);
    }

    @Test
    @DisplayName("давление: план и период уходят в сервис, ответ в конверте")
    void pressurePassesParameters() {
        var pressure = new UsagePlanPressureResponse(PLAN_ID, "pro", "Pro", FROM, TO, null, null,
                List.of());
        when(pressureService.pressure(PLAN_ID, FROM, TO)).thenReturn(pressure);
        var response = controller.pressure(PLAN_ID, FROM, TO);
        assertSame(pressure, response.getResponse());
        verify(pressureService).pressure(PLAN_ID, FROM, TO);
    }

    @Test
    @DisplayName("аналитика: незаданный период передаётся как null — умолчание в сервисе")
    void analyticsDefaultsInService() {
        when(analyticsService.analytics(null, null)).thenReturn(
                new UsagePlanAnalyticsListResponse(FROM, TO, List.of()));
        controller.analytics(null, null);
        verify(analyticsService).analytics(null, null);
    }

    @Nested
    @DisplayName("назначения")
    class Assignments {

        @Test
        @DisplayName("назначение берёт assignedBy из принципала")
        void assignUsesPrincipal() {
            AgimateUserPrincipal principal = new AgimateUserPrincipal(OPERATOR_ID.toString());

            controller.assign(USER_ID, principal, new AssignUsagePlanRequest(PLAN_ID));

            verify(planAssignmentService).assign(USER_ID, PLAN_ID, UUID.fromString(principal.id()));
        }

        @Test
        @DisplayName("снятие назначения отдаёт пустой ответ")
        void unassignReturnsEmpty() {
            AgimateUserPrincipal principal = new AgimateUserPrincipal(OPERATOR_ID.toString());
            SuccessResponse<Void> result = controller.unassign(USER_ID, principal);

            verify(usagePlanService).unassign(USER_ID, OPERATOR_ID);
            assertNull(result.getResponse());
        }
    }
}
