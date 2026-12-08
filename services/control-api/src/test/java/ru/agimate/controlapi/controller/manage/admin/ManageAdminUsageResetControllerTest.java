package ru.agimate.controlapi.controller.manage.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.usage.reset.CreateUsageResetRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.reset.UsageResetResponse;
import ru.agimate.controlapi.database.enums.ResetReason;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.usage.UsageResetService;
import ru.agimate.controlapi.service.usage.UsageResetService.PurchaseResult;
import ru.agimate.controlapi.service.usage.UsageWindowService;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ManageAdminUsageResetController: покупка и выдача сброса")
class ManageAdminUsageResetControllerTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 10, 0);
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID ACTOR_ID = UUID.randomUUID();

    @Mock
    private UsageResetService usageResetService;
    @Mock
    private UsageWindowService windowService;

    private ManageAdminUsageResetController controller;
    private AgimateUserPrincipal principal;

    @BeforeEach
    void setUp() {
        controller = new ManageAdminUsageResetController(usageResetService, windowService,
                Clock.fixed(NOW.toInstant(UTC), UTC));
        principal = new AgimateUserPrincipal(ACTOR_ID.toString());
    }

    private static CreateUsageResetRequest request(UsageWindowKind window, ResetReason reason,
                                                   String externalRef) {
        return new CreateUsageResetRequest(USER_ID, window, reason, externalRef);
    }

    @Nested
    @DisplayName("покупка")
    class Purchase {

        @Test
        @DisplayName("передаёт внешнюю ссылку в сервис и отдаёт результат")
        void delegatesPurchase() {
            LocalDateTime resetsAt = NOW.plusHours(5);
            when(usageResetService.purchase(USER_ID, "pay-1"))
                    .thenReturn(new PurchaseResult(true, resetsAt));

            UsageResetResponse response = controller.reset(principal,
                    request(UsageWindowKind.FIVE_HOURS, ResetReason.PURCHASE, "pay-1"))
                    .getResponse();

            assertTrue(response.applied());
            assertEquals(UsageWindowKind.FIVE_HOURS, response.window());
            assertEquals(resetsAt, response.resetsAt());
            verify(usageResetService).purchase(USER_ID, "pay-1");
        }

        @Test
        @DisplayName("покупка не пятичасового окна — 400")
        void purchaseOfWeekIsRejected() {
            assertThrows(BadRequestStatusException.class, () -> controller.reset(principal,
                    request(UsageWindowKind.WEEK, ResetReason.PURCHASE, "pay-1")));
            verifyNoInteractions(usageResetService);
        }

        @Test
        @DisplayName("покупка без внешней ссылки — 400")
        void blankExternalRefIsRejected() {
            assertThrows(BadRequestStatusException.class, () -> controller.reset(principal,
                    request(UsageWindowKind.FIVE_HOURS, ResetReason.PURCHASE, " ")));
            verifyNoInteractions(usageResetService);
        }
    }

    @Nested
    @DisplayName("выдача поддержкой и администратором")
    class Grant {

        @Test
        @DisplayName("выдаёт окно от имени принципала и берёт момент сброса из состояния окна")
        void delegatesGrant() {
            LocalDateTime resetsAt = NOW.plusDays(7);
            when(usageResetService.grant(USER_ID, UsageWindowKind.WEEK, ResetReason.SUPPORT,
                    ACTOR_ID)).thenReturn(true);
            when(windowService.states(USER_ID, NOW)).thenReturn(Map.of(
                    UsageWindowKind.FIVE_HOURS, new WindowState(NOW, NOW.plusHours(5), true),
                    UsageWindowKind.WEEK, new WindowState(NOW, resetsAt, true)));

            UsageResetResponse response = controller.reset(principal,
                    request(UsageWindowKind.WEEK, ResetReason.SUPPORT, null)).getResponse();

            assertTrue(response.applied());
            assertEquals(UsageWindowKind.WEEK, response.window());
            assertEquals(resetsAt, response.resetsAt());
            verify(usageResetService).grant(USER_ID, UsageWindowKind.WEEK, ResetReason.SUPPORT,
                    ACTOR_ID);
        }

        @Test
        @DisplayName("пользователю без якоря — applied=false и resetsAt=null")
        void grantWithoutAnchorIsReportedTruthfully() {
            when(usageResetService.grant(USER_ID, UsageWindowKind.WEEK, ResetReason.ADMIN,
                    ACTOR_ID)).thenReturn(false);
            when(windowService.states(USER_ID, NOW)).thenReturn(Map.of(
                    UsageWindowKind.FIVE_HOURS, new WindowState(null, null, false),
                    UsageWindowKind.WEEK, new WindowState(null, null, false)));

            UsageResetResponse response = controller.reset(principal,
                    request(UsageWindowKind.WEEK, ResetReason.ADMIN, null)).getResponse();

            assertFalse(response.applied());
            assertNull(response.resetsAt());
        }

        @Test
        @DisplayName("внешняя ссылка у выдачи — 400")
        void externalRefIsRejected() {
            assertThrows(BadRequestStatusException.class, () -> controller.reset(principal,
                    request(UsageWindowKind.WEEK, ResetReason.SUPPORT, "pay-1")));
            verifyNoInteractions(usageResetService, windowService);
        }

        @Test
        @DisplayName("повышение плана по API не выдаётся — 400")
        void upgradeIsRejected() {
            assertThrows(BadRequestStatusException.class, () -> controller.reset(principal,
                    request(UsageWindowKind.WEEK, ResetReason.UPGRADE, null)));
            verifyNoInteractions(usageResetService, windowService);
        }
    }
}
