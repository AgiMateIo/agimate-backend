package ru.agimate.controlapi.controller.manage.admin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.controlapi.controller.manage.dto.llm.LlmProviderResponse;
import ru.agimate.controlapi.controller.manage.dto.usage.CreateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageQuotaResponse;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.UsageQuota;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.service.LlmProviderService;
import ru.agimate.controlapi.service.SystemSkillBootstrap;
import ru.agimate.controlapi.service.usage.QuotaScope.LlmScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ProviderScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ToolScope;
import ru.agimate.controlapi.service.usage.UsageQuotaService;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Квоты живут в админском разделе, поэтому роль проверяет security-цепочка по пути
 * ({@code ManageAdminSectionTest}), а не контроллер. Здесь проверяется то, что осталось в
 * контроллере: провайдерская квота существует только у платформенного провайдера, и форма CRUD.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ManageAdminUsageQuotaController: квоты только для платформенных провайдеров и ресурсов")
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
                .window(SlidingWindow.FIVE_HOURS)
                .limitAmount(100L).build();
    }

    private static UsageQuota toolQuota() {
        return UsageQuota.builder().id(QUOTA_ID).resource(UsageResource.TOOL)
                .connectorCode("web").toolName("web_search").window(SlidingWindow.FIVE_HOURS)
                .limitAmount(5L).build();
    }

    @Nested
    @DisplayName("провайдерская область")
    class Provider {

        @Test
        @DisplayName("перечисляет квоты платформенного провайдера")
        void listsPlatformProvider() {
            when(usageQuotaService.scopeOf(PROVIDER_ID, null, null, null, null))
                    .thenReturn(new ProviderScope(PROVIDER_ID));
            when(llmProviderService.requirePlatform(PROVIDER_ID)).thenReturn(platformProvider());
            when(usageQuotaService.list(new ProviderScope(PROVIDER_ID)))
                    .thenReturn(List.of(providerQuota()));

            List<UsageQuotaResponse> result =
                    controller.list(PROVIDER_ID, null, null, null, null).getResponse();

            assertEquals(1, result.size());
            assertEquals(QUOTA_ID, result.get(0).id());
            assertEquals(PROVIDER_ID, result.get(0).providerId());
        }

        @Test
        @DisplayName("провайдер не платформенный — 404, листинг не читается")
        void nonPlatformProviderIsNotFound() {
            when(usageQuotaService.scopeOf(PROVIDER_ID, null, null, null, null))
                    .thenReturn(new ProviderScope(PROVIDER_ID));
            when(llmProviderService.requirePlatform(PROVIDER_ID))
                    .thenThrow(new NotFoundStatusException("Platform LLM provider not found"));

            assertThrows(NotFoundStatusException.class,
                    () -> controller.list(PROVIDER_ID, null, null, null, null));
            verify(usageQuotaService, never()).list(any());
        }

        @Test
        @DisplayName("создаёт квоту платформенного провайдера")
        void createsProviderQuota() {
            CreateUsageQuotaRequest request = new CreateUsageQuotaRequest(PROVIDER_ID, null, null,
                    null, null, SlidingWindow.FIVE_HOURS, 100L);
            when(usageQuotaService.scopeOf(PROVIDER_ID, null, null, null, null))
                    .thenReturn(new ProviderScope(PROVIDER_ID));
            when(llmProviderService.requirePlatform(PROVIDER_ID)).thenReturn(platformProvider());
            when(usageQuotaService.create(new ProviderScope(PROVIDER_ID), SlidingWindow.FIVE_HOURS,
                    100L)).thenReturn(providerQuota());

            UsageQuotaResponse created = controller.create(request).getResponse();

            assertEquals(100L, created.limitAmount());
        }

        @Test
        @DisplayName("меняет лимит и удаляет квоту платформенного провайдера")
        void updatesAndDeletes() {
            when(usageQuotaService.quota(QUOTA_ID)).thenReturn(providerQuota());
            when(usageQuotaService.scopeOf(any(UsageQuota.class)))
                    .thenReturn(new ProviderScope(PROVIDER_ID));
            when(llmProviderService.requirePlatform(PROVIDER_ID)).thenReturn(platformProvider());
            when(usageQuotaService.updateLimit(QUOTA_ID, 50L)).thenReturn(providerQuota());

            controller.update(QUOTA_ID, new UpdateUsageQuotaRequest(50L));
            controller.delete(QUOTA_ID);

            verify(usageQuotaService).updateLimit(QUOTA_ID, 50L);
            verify(usageQuotaService).delete(QUOTA_ID);
        }
    }

    @Nested
    @DisplayName("ресурсная область")
    class Resource {

        @Test
        @DisplayName("создаёт TOOL-квоту, провайдеры не читаются")
        void createsToolQuota() {
            CreateUsageQuotaRequest request = new CreateUsageQuotaRequest(null, UsageResource.TOOL,
                    null, "web", "web_search", SlidingWindow.FIVE_HOURS, 5L);
            when(usageQuotaService.scopeOf(null, UsageResource.TOOL, null, "web", "web_search"))
                    .thenReturn(new ToolScope("web", "web_search"));
            when(usageQuotaService.create(new ToolScope("web", "web_search"),
                    SlidingWindow.FIVE_HOURS, 5L)).thenReturn(toolQuota());

            controller.create(request);

            verify(usageQuotaService).create(new ToolScope("web", "web_search"),
                    SlidingWindow.FIVE_HOURS, 5L);
            verifyNoInteractions(llmProviderService);
        }

        @Test
        @DisplayName("перечисляет LLM-квоту назначения")
        void listsPurposeQuota() {
            when(usageQuotaService.scopeOf(null, UsageResource.LLM, LlmPurpose.CHAT, null, null))
                    .thenReturn(new LlmScope(LlmPurpose.CHAT));
            when(usageQuotaService.list(new LlmScope(LlmPurpose.CHAT))).thenReturn(List.of());

            controller.list(null, UsageResource.LLM, LlmPurpose.CHAT, null, null);

            verify(usageQuotaService).list(new LlmScope(LlmPurpose.CHAT));
            verifyNoInteractions(llmProviderService);
        }

        @Test
        @DisplayName("без фильтров — платформенные провайдеры и все ресурсные квоты")
        void defaultListingMergesPlatformAndResources() {
            when(llmProviderService.listPlatformProviders())
                    .thenReturn(List.of(LlmProviderResponse.from(platformProvider())));
            when(usageQuotaService.list(new ProviderScope(PROVIDER_ID)))
                    .thenReturn(List.of(providerQuota()));
            when(usageQuotaService.listResourceQuotas()).thenReturn(List.of(toolQuota()));

            List<UsageQuotaResponse> result =
                    controller.list(null, null, null, null, null).getResponse();

            assertEquals(2, result.size());
            verify(usageQuotaService).list(new ProviderScope(PROVIDER_ID));
            verify(usageQuotaService).listResourceQuotas();
        }
    }
}
