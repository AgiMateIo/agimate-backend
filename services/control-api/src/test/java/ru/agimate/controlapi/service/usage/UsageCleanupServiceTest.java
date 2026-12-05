package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageCleanupService: старые бакеты удаляются порциями")
class UsageCleanupServiceTest {

    private static final LocalDateTime CUTOFF = LocalDateTime.of(2026, 9, 6, 0, 0);

    @Mock
    private UsageCounterRepository counterRepository;

    @InjectMocks
    private UsageCleanupService service;

    @Nested
    @DisplayName("уборка")
    class Purge {

        @Test
        @DisplayName("полная порция — ещё один заход, пока не придёт ноль")
        void keepsDeletingWhileBatchesAreFull() {
            when(counterRepository.deleteOldBuckets(CUTOFF, UsageCleanupService.BATCH_SIZE))
                    .thenReturn(UsageCleanupService.BATCH_SIZE, 0);

            int deleted = service.purge(CUTOFF);

            assertEquals(UsageCleanupService.BATCH_SIZE, deleted);
            verify(counterRepository, times(2))
                    .deleteOldBuckets(CUTOFF, UsageCleanupService.BATCH_SIZE);
        }

        @Test
        @DisplayName("неполная порция — последний заход")
        void partialBatchEndsTheSweep() {
            when(counterRepository.deleteOldBuckets(CUTOFF, UsageCleanupService.BATCH_SIZE))
                    .thenReturn(3);

            assertEquals(3, service.purge(CUTOFF));
            verify(counterRepository).deleteOldBuckets(CUTOFF, UsageCleanupService.BATCH_SIZE);
        }

        @Test
        @DisplayName("старых бакетов нет — один заход и ноль")
        void nothingToDelete() {
            when(counterRepository.deleteOldBuckets(CUTOFF, UsageCleanupService.BATCH_SIZE))
                    .thenReturn(0);

            assertEquals(0, service.purge(CUTOFF));
            verify(counterRepository, times(1))
                    .deleteOldBuckets(CUTOFF, UsageCleanupService.BATCH_SIZE);
        }

        @Test
        @DisplayName("граница передаётся в запрос как есть — новые бакеты не трогаются")
        void cutoffIsPassedThrough() {
            when(counterRepository.deleteOldBuckets(CUTOFF, UsageCleanupService.BATCH_SIZE))
                    .thenReturn(0);

            service.purge(CUTOFF);

            verify(counterRepository).deleteOldBuckets(CUTOFF, UsageCleanupService.BATCH_SIZE);
        }
    }
}
