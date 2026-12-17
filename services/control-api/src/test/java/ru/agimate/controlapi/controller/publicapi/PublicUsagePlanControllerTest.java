package ru.agimate.controlapi.controller.publicapi;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.controlapi.controller.publicapi.dto.PublicUsagePlanResponse;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanView;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PublicUsagePlanController — список планов без авторизации")
class PublicUsagePlanControllerTest {

    @Mock
    private UsagePlanService usagePlanService;
    @InjectMocks
    private PublicUsagePlanController controller;

    @Test
    @DisplayName("отдаёт только не-системные планы с публичным кэшем")
    void listsNonSystemPlansCached() {
        UsagePlan free = UsagePlan.builder()
                .id(UUID.randomUUID()).code("free").name("Free").isSystem(true).build();
        UsagePlan pro = UsagePlan.builder()
                .id(UUID.randomUUID()).code("pro").name("Pro").isSystem(false).build();
        when(usagePlanService.listWithoutAssignments()).thenReturn(List.of(
                new PlanView(free, new PlanLimits(new BigDecimal("5"), new BigDecimal("100")),
                        List.of(), 0),
                new PlanView(pro, new PlanLimits(new BigDecimal("250"), new BigDecimal("5000")),
                        List.of(UsagePlanLimit.builder()
                                .planId(pro.getId()).window(UsageWindowKind.WEEK)
                                .limitPoints(new BigDecimal("1500"))
                                .resource(UsageResource.TOOL).build()), 2)));

        ResponseEntity<SuccessResponse<List<PublicUsagePlanResponse>>> response =
                controller.list();

        assertEquals(1, response.getBody().getResponse().size());
        PublicUsagePlanResponse plan = response.getBody().getResponse().get(0);
        assertEquals("pro", plan.code());
        assertEquals(new PublicUsagePlanResponse.Limits(
                new BigDecimal("250"), new BigDecimal("5000")), plan.limits());
        assertEquals(1, plan.caps().size());
        assertTrue(response.getHeaders().getCacheControl().contains("max-age=300"));
    }

    @Test
    @DisplayName("отключённые планы и системные планы с другим кодом не отдаются")
    void excludesDisabledAndSystemPlans() {
        UsagePlan disabled = UsagePlan.builder()
                .id(UUID.randomUUID()).code("start").name("Start").isSystem(false)
                .enabled(false).build();
        UsagePlan system = UsagePlan.builder()
                .id(UUID.randomUUID()).code("internal").name("Internal").isSystem(true).build();
        when(usagePlanService.listWithoutAssignments()).thenReturn(List.of(
                new PlanView(disabled, new PlanLimits(new BigDecimal("5"), new BigDecimal("100")),
                        List.of(), 0),
                new PlanView(system, new PlanLimits(new BigDecimal("5"), new BigDecimal("100")),
                        List.of(), 0)));

        ResponseEntity<SuccessResponse<List<PublicUsagePlanResponse>>> response =
                controller.list();

        assertTrue(response.getBody().getResponse().isEmpty());
    }
}
