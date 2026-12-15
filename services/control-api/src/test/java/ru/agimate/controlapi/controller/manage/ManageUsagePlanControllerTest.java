package ru.agimate.controlapi.controller.manage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.SuccessResponse;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.GiftUsagePlanRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.PlanRefResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.plan.UsagePlanOverviewResponse;
import ru.agimate.controlapi.service.usage.plan.PlanGiftService;
import ru.agimate.controlapi.service.usage.plan.UsagePlanViewService;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ManageUsagePlanController — свой план и подарок")
class ManageUsagePlanControllerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PLAN_ID = UUID.randomUUID();

    @Mock
    private UsagePlanViewService usagePlanViewService;
    @Mock
    private PlanGiftService planGiftService;
    @InjectMocks
    private ManageUsagePlanController controller;

    @Test
    @DisplayName("подарок выдаётся пользователю из принципала и возвращает обзор плана")
    void giftGrantsForPrincipalAndReturnsOverview() {
        AgimateUserPrincipal principal = new AgimateUserPrincipal(USER_ID.toString());
        UsagePlanOverviewResponse overview = new UsagePlanOverviewResponse(
                new PlanRefResponse("pro", "Pro", "ASSIGNED"), List.of());
        when(usagePlanViewService.overview(USER_ID)).thenReturn(overview);

        SuccessResponse<UsagePlanOverviewResponse> result =
                controller.gift(principal, new GiftUsagePlanRequest(PLAN_ID));

        InOrder order = inOrder(planGiftService, usagePlanViewService);
        order.verify(planGiftService).grant(USER_ID, PLAN_ID);
        order.verify(usagePlanViewService).overview(USER_ID);
        assertEquals(overview, result.getResponse());
    }
}
