package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageLogSortField;
import ru.agimate.controlapi.controller.manage.dto.usage.UsagePayerFilter;
import ru.agimate.controlapi.database.entities.UsageLog;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageLogQueryService: страница журнала с фильтрами")
class UsageLogQueryServiceTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final LocalDateTime FROM = LocalDateTime.of(2026, 12, 1, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 12, 9, 0, 0);

    @Mock
    private UsageLogRepository repository;
    private UsageLogQueryService service;

    @BeforeEach
    void setUp() {
        service = new UsageLogQueryService(repository);
    }

    @Test
    @DisplayName("ALL снимает фильтр плательщика")
    void allDropsPayer() {
        when(repository.findForAdmin(any(), any(), any(), any(), any(), any()))
                .thenReturn(Page.empty());

        service.rows(UsagePayerFilter.ALL, USER_ID, AGENT_ID, FROM, TO,
                UsageLogSortField.CREATED_AT, Sort.Direction.DESC, 0, 20);

        verify(repository).findForAdmin(isNull(), eq(USER_ID), eq(AGENT_ID), eq(FROM), eq(TO),
                any(Pageable.class));
    }

    @Test
    @DisplayName("PLATFORM сужается до плательщика, период и размер страницы уходят в запрос")
    void filtersAndPageCaps() {
        when(repository.findForAdmin(any(), any(), any(), any(), any(), any()))
                .thenReturn(Page.empty());
        var pageable = ArgumentCaptor.forClass(Pageable.class);

        service.rows(UsagePayerFilter.PLATFORM, USER_ID, AGENT_ID, FROM, TO,
                UsageLogSortField.POINTS, Sort.Direction.ASC, 2, 1000);

        verify(repository).findForAdmin(eq(UsagePayer.PLATFORM), eq(USER_ID), eq(AGENT_ID),
                eq(FROM), eq(TO), pageable.capture());
        assertEquals(2, pageable.getValue().getPageNumber());
        assertEquals(100, pageable.getValue().getPageSize());
        assertEquals("points", pageable.getValue().getSort().getOrderFor("points").getProperty());
        assertEquals(Sort.Direction.ASC, pageable.getValue().getSort().getOrderFor("points").getDirection());
    }

    @Test
    @DisplayName("пустой и перевёрнутый период — 400, запрос не выполняется")
    void rejectsEmptyPeriod() {
        assertThrows(BadRequestStatusException.class, () -> service.rows(
                UsagePayerFilter.PLATFORM, null, null, TO, TO,
                UsageLogSortField.CREATED_AT, Sort.Direction.DESC, 0, 20));
        assertThrows(BadRequestStatusException.class, () -> service.rows(
                UsagePayerFilter.PLATFORM, null, null, TO, FROM,
                UsageLogSortField.CREATED_AT, Sort.Direction.DESC, 0, 20));
        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("строка журнала маппится в ответ, числа страницы сохраняются")
    void mapsRows() {
        var row = UsageLog.builder().id(UUID.randomUUID()).callId("tool:1").payer(UsagePayer.PLATFORM)
                .points(new BigDecimal("2.5")).inputTokens(10).outputTokens(20).build();
        when(repository.findForAdmin(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 20), 1));

        var page = service.rows(UsagePayerFilter.PLATFORM, null, null, null, null,
                UsageLogSortField.CREATED_AT, Sort.Direction.DESC, 0, 20);

        assertEquals(1, page.getTotalElements());
        assertEquals("tool:1", page.getContent().getFirst().callId());
        assertEquals(new BigDecimal("2.5"), page.getContent().getFirst().points());
    }
}
