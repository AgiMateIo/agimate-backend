package ru.agimate.controlapi.service.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.database.entities.LlmQuota;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;
import ru.agimate.controlapi.database.repositories.LlmQuotaRepository;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("LlmQuotaService")
class LlmQuotaServiceTest {

    private static final UUID PROVIDER_ID = UUID.randomUUID();

    @Mock
    private LlmQuotaRepository quotaRepository;

    @InjectMocks
    private LlmQuotaService service;

    @Nested
    @DisplayName("CRUD BYOK-квот")
    class Crud {

        @Test
        @DisplayName("дубликат (провайдер, субъект, окно) → 409")
        void duplicateConflicts() {
            when(quotaRepository.existsByLlmProviderIdAndSubjectKindAndWindow(
                    PROVIDER_ID, UsageSubjectKind.TOTAL, SlidingWindow.DAY)).thenReturn(true);

            assertThrows(ConflictStatusException.class,
                    () -> service.create(PROVIDER_ID, UsageSubjectKind.TOTAL, SlidingWindow.DAY, 1000));
        }

        @Test
        @DisplayName("окно, которое ещё не проверяется, → 400 и ничего не сохраняется")
        void unsupportedWindowRejected() {
            assertThrows(BadRequestStatusException.class,
                    () -> service.create(PROVIDER_ID, UsageSubjectKind.TOTAL, SlidingWindow.WEEK, 1000));
            verifyNoInteractions(quotaRepository);
        }

        @Test
        @DisplayName("создание сохраняет все поля")
        void createPersists() {
            when(quotaRepository.existsByLlmProviderIdAndSubjectKindAndWindow(any(), any(), any()))
                    .thenReturn(false);
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            LlmQuota created = service.create(PROVIDER_ID, UsageSubjectKind.TOTAL, SlidingWindow.DAY, 1000);

            verify(quotaRepository).save(any());
            assertTrue(created.getLimitAmount() == 1000
                    && created.getSubjectKind() == UsageSubjectKind.TOTAL
                    && created.getWindow() == SlidingWindow.DAY);
        }

        @Test
        @DisplayName("удаление чужого/несуществующего id → 404")
        void deleteMissing() {
            when(quotaRepository.findByIdAndLlmProviderId(any(), eq(PROVIDER_ID)))
                    .thenReturn(Optional.empty());

            assertThrows(NotFoundStatusException.class,
                    () -> service.delete(PROVIDER_ID, UUID.randomUUID()));
        }
    }
}
