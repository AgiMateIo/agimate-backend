package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageQuotaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageQuotaService: CRUD квоты кошелька провайдера")
class UsageQuotaServiceTest {

    private static final UUID PROVIDER_ID = UUID.randomUUID();

    @Mock
    private UsageQuotaRepository quotaRepository;

    @InjectMocks
    private UsageQuotaService service;

    @Nested
    @DisplayName("создание")
    class Create {

        @Test
        @DisplayName("строка несёт провайдера, окно и лимит")
        void providerRowShape() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of());
            when(quotaRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

            UsageQuota created = service.create(PROVIDER_ID, UsageWindowKind.FIVE_HOURS, 100);

            assertEquals(PROVIDER_ID, created.getProviderId());
            assertEquals(UsageWindowKind.FIVE_HOURS, created.getWindow());
            assertEquals(100L, created.getLimitAmount());
        }

        @Test
        @DisplayName("дубликат провайдера и окна → 409")
        void duplicateConflicts() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(
                    UsageQuota.builder().providerId(PROVIDER_ID)
                            .window(UsageWindowKind.FIVE_HOURS).limitAmount(10L).build()));

            assertThrows(ConflictStatusException.class, () -> service.create(
                    PROVIDER_ID, UsageWindowKind.FIVE_HOURS, 100));
            verify(quotaRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("неположительный лимит — 400, база не трогается")
        void nonPositiveLimitIsRejected() {
            assertThrows(BadRequestStatusException.class,
                    () -> service.create(PROVIDER_ID, UsageWindowKind.FIVE_HOURS, 0));
            verify(quotaRepository, never()).findAllByProviderId(any());
        }

        @Test
        @DisplayName("принимаются оба окна — пятичасовое и недельное")
        void everyWindowAccepted() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of());
            when(quotaRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

            for (UsageWindowKind window : UsageWindowKind.values()) {
                service.create(PROVIDER_ID, window, 1);
            }

            ArgumentCaptor<UsageQuota> saved = ArgumentCaptor.forClass(UsageQuota.class);
            verify(quotaRepository, times(UsageWindowKind.values().length)).saveAndFlush(saved.capture());
            assertEquals(List.of(UsageWindowKind.values()), saved.getAllValues().stream()
                    .map(UsageQuota::getWindow).toList());
        }

        @Test
        @DisplayName("гонка с параллельным созданием: нарушение уникального ключа → 409, а не 500")
        void concurrentDuplicateConflicts() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of());
            when(quotaRepository.saveAndFlush(any()))
                    .thenThrow(new DataIntegrityViolationException("uq_usage_quotas_key"));

            assertThrows(ConflictStatusException.class, () -> service.create(
                    PROVIDER_ID, UsageWindowKind.FIVE_HOURS, 100));
        }
    }

    @Nested
    @DisplayName("листинг, изменение и удаление")
    class Lifecycle {

        @Test
        @DisplayName("листинг возвращает строки провайдера")
        void providerListing() {
            UsageQuota fiveHours = UsageQuota.builder().id(UUID.randomUUID()).providerId(PROVIDER_ID)
                    .window(UsageWindowKind.FIVE_HOURS).build();
            UsageQuota week = UsageQuota.builder().id(UUID.randomUUID()).providerId(PROVIDER_ID)
                    .window(UsageWindowKind.WEEK).build();
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(fiveHours, week));

            assertEquals(List.of(fiveHours, week), service.list(PROVIDER_ID));
        }

        @Test
        @DisplayName("изменение лимита: строки нет → 404")
        void updateMissing() {
            when(quotaRepository.findById(any())).thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class,
                    () -> service.updateLimit(UUID.randomUUID(), 10));
        }

        @Test
        @DisplayName("изменение лимита сохраняет новое значение")
        void updateLimit() {
            UUID quotaId = UUID.randomUUID();
            UsageQuota row = UsageQuota.builder().id(quotaId).providerId(PROVIDER_ID)
                    .window(UsageWindowKind.FIVE_HOURS).limitAmount(10L).build();
            when(quotaRepository.findById(quotaId)).thenReturn(Optional.of(row));
            when(quotaRepository.save(row)).thenReturn(row);

            UsageQuota updated = service.updateLimit(quotaId, 99);

            assertEquals(99L, updated.getLimitAmount());
        }

        @Test
        @DisplayName("удаление несуществующей строки → 404, delete не зовётся")
        void deleteMissing() {
            when(quotaRepository.findById(any())).thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class, () -> service.delete(UUID.randomUUID()));
            verify(quotaRepository, never()).delete(any());
        }

        @Test
        @DisplayName("удаление существующей строки")
        void deleteExisting() {
            UUID quotaId = UUID.randomUUID();
            UsageQuota row = UsageQuota.builder().id(quotaId).providerId(PROVIDER_ID).build();
            when(quotaRepository.findById(quotaId)).thenReturn(Optional.of(row));

            service.delete(quotaId);

            verify(quotaRepository).delete(row);
        }
    }
}
