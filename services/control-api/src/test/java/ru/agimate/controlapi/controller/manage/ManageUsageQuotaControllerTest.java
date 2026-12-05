package ru.agimate.controlapi.controller.manage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.common.security.UserRole;
import ru.agimate.common.security.jwt.AgimateUserPrincipal;
import ru.agimate.controlapi.controller.manage.dto.usage.CreateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UpdateUsageQuotaRequest;
import ru.agimate.controlapi.controller.manage.dto.usage.UsageQuotaResponse;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.LlmQuota;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Права канонической квоты: провайдерская область — владелец (или админ платформенного
 * провайдера), ресурсная — только админ. Проверка живёт в контроллере, поэтому тест держит мок
 * сервиса и смотрит, доходит ли вызов до CRUD.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ManageUsageQuotaController: права квот по областям")
class ManageUsageQuotaControllerTest {

    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_ID = UUID.randomUUID();
    private static final UUID QUOTA_ID = UUID.randomUUID();

    private static final AgimateUserPrincipal USER = new AgimateUserPrincipal(USER_ID.toString());
    private static final AgimateUserPrincipal ADMIN =
            AgimateUserPrincipal.fromUser(USER_ID.toString(), UserRole.ADMIN, null);

    @Mock
    private UsageQuotaService usageQuotaService;
    @Mock
    private LlmProviderService llmProviderService;

    private ManageUsageQuotaController controller;

    @BeforeEach
    void setUp() {
        controller = new ManageUsageQuotaController(usageQuotaService, llmProviderService);
    }

    private static LlmProvider ownedProvider() {
        return LlmProvider.builder().id(PROVIDER_ID).userId(USER_ID).name("my-openrouter").build();
    }

    private static LlmProvider platformProvider() {
        return LlmProvider.builder().id(PROVIDER_ID).userId(SystemSkillBootstrap.SYSTEM_USER_ID)
                .name("platform").build();
    }

    private static LlmQuota providerQuota() {
        return LlmQuota.builder().id(QUOTA_ID).llmProviderId(PROVIDER_ID)
                .subjectKind(UsageSubjectKind.TOTAL).window(SlidingWindow.DAY)
                .metric(QuotaMetric.POINTS).limitAmount(100L).build();
    }

    private static LlmQuota toolQuota() {
        return LlmQuota.builder().id(QUOTA_ID).resource(UsageResource.TOOL)
                .connectorCode("web").toolName("web_search").window(SlidingWindow.DAY)
                .metric(QuotaMetric.POINTS).limitAmount(5L).build();
    }

    @Nested
    @DisplayName("провайдерская область")
    class Provider {

        @Test
        @DisplayName("владелец перечисляет квоты своего провайдера")
        void ownerLists() {
            when(usageQuotaService.scopeOf(PROVIDER_ID, null, null, null, null))
                    .thenReturn(new ProviderScope(PROVIDER_ID));
            when(llmProviderService.requireOwnedOrPlatformAdmin(PROVIDER_ID, USER_ID, false))
                    .thenReturn(ownedProvider());
            when(usageQuotaService.list(new ProviderScope(PROVIDER_ID)))
                    .thenReturn(List.of(providerQuota()));

            List<UsageQuotaResponse> result =
                    controller.list(USER, PROVIDER_ID, null, null, null, null).getResponse();

            assertEquals(1, result.size());
            assertEquals(QUOTA_ID, result.get(0).id());
            assertEquals(PROVIDER_ID, result.get(0).providerId());
        }

        @Test
        @DisplayName("чужой провайдер — 404 от requireOwnedOrPlatformAdmin, листинг не читается")
        void foreignProviderIsNotFound() {
            when(usageQuotaService.scopeOf(PROVIDER_ID, null, null, null, null))
                    .thenReturn(new ProviderScope(PROVIDER_ID));
            when(llmProviderService.requireOwnedOrPlatformAdmin(PROVIDER_ID, USER_ID, false))
                    .thenThrow(new NotFoundStatusException("LLM provider not found"));

            assertThrows(NotFoundStatusException.class,
                    () -> controller.list(USER, PROVIDER_ID, null, null, null, null));
            verify(usageQuotaService, never()).list(any());
        }

        @Test
        @DisplayName("владелец создаёт квоту")
        void ownerCreates() {
            CreateUsageQuotaRequest request = new CreateUsageQuotaRequest(PROVIDER_ID, null, null,
                    null, null, QuotaMetric.POINTS, SlidingWindow.DAY, 100L);
            when(usageQuotaService.scopeOf(PROVIDER_ID, null, null, null, null))
                    .thenReturn(new ProviderScope(PROVIDER_ID));
            when(llmProviderService.requireOwnedOrPlatformAdmin(PROVIDER_ID, USER_ID, false))
                    .thenReturn(ownedProvider());
            when(usageQuotaService.create(new ProviderScope(PROVIDER_ID), SlidingWindow.DAY,
                    QuotaMetric.POINTS, 100L)).thenReturn(providerQuota());

            UsageQuotaResponse created = controller.create(USER, request).getResponse();

            assertEquals(100L, created.limitAmount());
            assertEquals(QuotaMetric.POINTS, created.metric());
        }

        @Test
        @DisplayName("владелец меняет лимит и удаляет квоту")
        void ownerUpdatesAndDeletes() {
            when(usageQuotaService.quota(QUOTA_ID)).thenReturn(providerQuota());
            when(usageQuotaService.scopeOf(any(LlmQuota.class))).thenReturn(new ProviderScope(PROVIDER_ID));
            when(llmProviderService.requireOwnedOrPlatformAdmin(PROVIDER_ID, USER_ID, false))
                    .thenReturn(ownedProvider());
            when(usageQuotaService.updateLimit(QUOTA_ID, 50L)).thenReturn(providerQuota());

            controller.update(USER, QUOTA_ID, new UpdateUsageQuotaRequest(50L));
            controller.delete(USER, QUOTA_ID);

            verify(usageQuotaService).updateLimit(QUOTA_ID, 50L);
            verify(usageQuotaService).delete(QUOTA_ID);
        }

        @Test
        @DisplayName("админ управляет квотой платформенного провайдера")
        void adminManagesPlatformProvider() {
            when(usageQuotaService.scopeOf(PROVIDER_ID, null, null, null, null))
                    .thenReturn(new ProviderScope(PROVIDER_ID));
            when(llmProviderService.requireOwnedOrPlatformAdmin(PROVIDER_ID, USER_ID, true))
                    .thenReturn(platformProvider());
            when(usageQuotaService.list(new ProviderScope(PROVIDER_ID))).thenReturn(List.of());

            controller.list(ADMIN, PROVIDER_ID, null, null, null, null);

            verify(llmProviderService).requireOwnedOrPlatformAdmin(PROVIDER_ID, USER_ID, true);
            verify(usageQuotaService).list(new ProviderScope(PROVIDER_ID));
        }
    }

    @Nested
    @DisplayName("ресурсная область")
    class Resource {

        @Test
        @DisplayName("админ создаёт и перечисляет TOOL-квоту, провайдеры не читаются")
        void adminManagesToolQuota() {
            CreateUsageQuotaRequest request = new CreateUsageQuotaRequest(null, UsageResource.TOOL,
                    null, "web", "web_search", QuotaMetric.POINTS, SlidingWindow.DAY, 5L);
            when(usageQuotaService.scopeOf(null, UsageResource.TOOL, null, "web", "web_search"))
                    .thenReturn(new ToolScope("web", "web_search"));
            when(usageQuotaService.create(new ToolScope("web", "web_search"), SlidingWindow.DAY,
                    QuotaMetric.POINTS, 5L)).thenReturn(toolQuota());

            controller.create(ADMIN, request);
            verify(usageQuotaService).create(new ToolScope("web", "web_search"), SlidingWindow.DAY,
                    QuotaMetric.POINTS, 5L);
            verifyNoInteractions(llmProviderService);
        }

        @Test
        @DisplayName("админ перечисляет LLM-квоту назначения")
        void adminListsPurposeQuota() {
            when(usageQuotaService.scopeOf(null, UsageResource.LLM, LlmPurpose.CHAT, null, null))
                    .thenReturn(new LlmScope(LlmPurpose.CHAT));
            when(usageQuotaService.list(new LlmScope(LlmPurpose.CHAT))).thenReturn(List.of());

            controller.list(ADMIN, null, UsageResource.LLM, LlmPurpose.CHAT, null, null);

            verify(usageQuotaService).list(new LlmScope(LlmPurpose.CHAT));
            verifyNoInteractions(llmProviderService);
        }

        @Test
        @DisplayName("пользователю ресурсная квота запрещена — 403 и ни одного вызова CRUD")
        void userIsForbidden() {
            CreateUsageQuotaRequest request = new CreateUsageQuotaRequest(null, UsageResource.TOOL,
                    null, "web", "web_search", QuotaMetric.POINTS, SlidingWindow.DAY, 5L);
            when(usageQuotaService.scopeOf(null, UsageResource.TOOL, null, "web", "web_search"))
                    .thenReturn(new ToolScope("web", "web_search"));

            assertThrows(ForbiddenStatusException.class, () -> controller.create(USER, request));
            assertThrows(ForbiddenStatusException.class,
                    () -> controller.list(USER, null, UsageResource.TOOL, null, "web", "web_search"));
            verify(usageQuotaService, never()).create(any(), any(), any(), anyLong());
            verify(usageQuotaService, never()).list(any());
            verifyNoInteractions(llmProviderService);
        }
    }
}
