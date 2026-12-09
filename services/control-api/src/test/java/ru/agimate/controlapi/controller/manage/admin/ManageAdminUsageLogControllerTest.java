package ru.agimate.controlapi.controller.manage.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageLogRowResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageLogSortField;
import ru.agimate.controlapi.controller.manage.dto.usage.UsagePayerFilter;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.usage.UsageLogQueryService;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ManageAdminUsageLogController: параметры и конверт")
class ManageAdminUsageLogControllerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 1, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 12, 9, 0, 0);

    @Mock
    private UsageLogQueryService service;
    private ManageAdminUsageLogController controller;

    @BeforeEach
    void setUp() {
        controller = new ManageAdminUsageLogController(service);
    }

    // A direct method call bypasses @RequestParam, so it cannot exercise the defaults: this test
    // pins pass-through only. The defaults live in the controller's annotations and are checked by
    // a live request, as with the neighbouring controllers.
    @Test
    @DisplayName("параметры уходят в сервис без изменений")
    void passesParameters() {
        when(service.rows(any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(Page.empty());

        var response = controller.list(UsagePayerFilter.USER, USER_ID, AGENT_ID, FROM, TO,
                UsageLogSortField.POINTS, Sort.Direction.ASC, 3, 50);

        assertNotNull(response.getResponse());
        verify(service).rows(eq(UsagePayerFilter.USER), eq(USER_ID), eq(AGENT_ID), eq(FROM), eq(TO),
                eq(UsageLogSortField.POINTS), eq(Sort.Direction.ASC), eq(3), eq(50));
    }

    @Test
    @DisplayName("страница отдаётся в PageResponse с числами")
    void wrapsPage() {
        var row = new UsageLogRowResponse(UUID.randomUUID(), "call", null, UUID.randomUUID(),
                UUID.randomUUID(), null, "model", "CHAT", UsageResource.LLM, null, null, null,
                new BigDecimal("1.5"), PricingMode.ESTIMATE, null, 1, 2, null, null,
                UsagePayer.PLATFORM, LocalDateTime.now());
        when(service.rows(any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 20), 1));

        var response = controller.list(UsagePayerFilter.PLATFORM, null, null, null, null,
                UsageLogSortField.CREATED_AT, Sort.Direction.DESC, 0, 20);

        assertEquals(1, response.getResponse().totalElements());
        assertEquals("call", response.getResponse().content().getFirst().callId());
    }
}
