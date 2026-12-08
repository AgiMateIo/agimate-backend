package ru.agimate.controlapi.controller.manage.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.controller.manage.dto.usage.CreateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageQuotaResponse;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.LlmProviderService;
import ru.agimate.controlapi.service.SystemSkillBootstrap;
import ru.agimate.controlapi.service.usage.UsageQuotaService;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Квоты живут в админском разделе, поэтому роль проверяет security-цепочка по пути
 * ({@code ManageAdminSectionTest}), а не контроллер. Здесь проверяется то, что осталось в
 * контроллере: квота существует только у платформенного провайдера, и форма CRUD.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ManageAdminUsageQuotaController: квоты только для платформенных провайдеров")
class ManageAdminUsageQuotaControllerTest {

    private static final UUID PROVIDER_ID = UUID.randomUUID();
    private static final UUID QUOTA_ID = UUID.randomUUID();

    @Mock
    private UsageQuotaService usageQuotaService;
    @Mock
    private LlmProviderService llmProviderService;

    private ManageAdminUsageQuotaController controller;

    @BeforeEach
    void setUp() {
        controller = new ManageAdminUsageQuotaController(usageQuotaService, llmProviderService);
    }

    private static LlmProvider platformProvider() {
        return LlmProvider.builder().id(PROVIDER_ID).userId(SystemSkillBootstrap.SYSTEM_USER_ID)
                .name("platform").build();
    }

    private static UsageQuota providerQuota() {
        return UsageQuota.builder().id(QUOTA_ID).providerId(PROVIDER_ID)
                .window(UsageWindowKind.FIVE_HOURS)
                .limitAmount(100L).build();
    }

    @Nested
    @DisplayName("листинг")
    class Listing {

        @Test
        @DisplayName("перечисляет квоты платформенного провайдера")
        void listsPlatformProvider() {
            when(llmProviderService.requirePlatform(PROVIDER_ID)).thenReturn(platformProvider());
            when(usageQuotaService.list(PROVIDER_ID)).thenReturn(List.of(providerQuota()));

            List<UsageQuotaResponse> result = controller.list(PROVIDER_ID).getResponse();

            assertEquals(1, result.size());
            assertEquals(QUOTA_ID, result.get(0).id());
            assertEquals(PROVIDER_ID, result.get(0).providerId());
        }

        @Test
        @DisplayName("провайдер не платформенный — 404, листинг не читается")
        void nonPlatformProviderIsNotFound() {
            when(llmProviderService.requirePlatform(PROVIDER_ID))
                    .thenThrow(new NotFoundStatusException("Platform LLM provider not found"));

            assertThrows(NotFoundStatusException.class, () -> controller.list(PROVIDER_ID));
            verify(usageQuotaService, never()).list(any());
        }
    }

    @Nested
    @DisplayName("запись")
    class Mutation {

        @Test
        @DisplayName("создаёт квоту платформенного провайдера")
        void createsProviderQuota() {
            CreateUsageQuotaRequest request =
                    new CreateUsageQuotaRequest(PROVIDER_ID, UsageWindowKind.FIVE_HOURS, 100L);
            when(llmProviderService.requirePlatform(PROVIDER_ID)).thenReturn(platformProvider());
            when(usageQuotaService.create(PROVIDER_ID, UsageWindowKind.FIVE_HOURS, 100L))
                    .thenReturn(providerQuota());

            UsageQuotaResponse created = controller.create(request).getResponse();

            assertEquals(100L, created.limitAmount());
        }

        @Test
        @DisplayName("создание у не платформенного провайдера — 404, строка не пишется")
        void createNonPlatformIsNotFound() {
            CreateUsageQuotaRequest request =
                    new CreateUsageQuotaRequest(PROVIDER_ID, UsageWindowKind.FIVE_HOURS, 100L);
            when(llmProviderService.requirePlatform(PROVIDER_ID))
                    .thenThrow(new NotFoundStatusException("Platform LLM provider not found"));

            assertThrows(NotFoundStatusException.class, () -> controller.create(request));
            verify(usageQuotaService, never()).create(any(), any(), anyLong());
        }

        @Test
        @DisplayName("меняет лимит и удаляет квоту платформенного провайдера")
        void updatesAndDeletes() {
            when(usageQuotaService.quota(QUOTA_ID)).thenReturn(providerQuota());
            when(llmProviderService.requirePlatform(PROVIDER_ID)).thenReturn(platformProvider());
            when(usageQuotaService.updateLimit(QUOTA_ID, 50L)).thenReturn(providerQuota());

            controller.update(QUOTA_ID, new UpdateUsageQuotaRequest(50L));
            controller.delete(QUOTA_ID);

            verify(usageQuotaService).updateLimit(QUOTA_ID, 50L);
            verify(usageQuotaService).delete(QUOTA_ID);
        }

        @Test
        @DisplayName("квота чужого провайдера — 404, изменение и удаление не доходят до сервиса")
        void foreignQuotaIsNotFound() {
            when(usageQuotaService.quota(QUOTA_ID)).thenReturn(providerQuota());
            when(llmProviderService.requirePlatform(PROVIDER_ID))
                    .thenThrow(new NotFoundStatusException("Platform LLM provider not found"));

            assertThrows(NotFoundStatusException.class,
                    () -> controller.update(QUOTA_ID, new UpdateUsageQuotaRequest(50L)));
            assertThrows(NotFoundStatusException.class, () -> controller.delete(QUOTA_ID));
            verify(usageQuotaService, never()).updateLimit(any(), anyLong());
            verify(usageQuotaService, never()).delete(any());
        }
    }
}
