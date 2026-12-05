package ru.agimate.controlapi.service.usage;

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
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageSubjectKind;
import ru.agimate.controlapi.database.repositories.LlmQuotaRepository;
import ru.agimate.controlapi.service.usage.QuotaScope.LlmScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ProviderScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ToolScope;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageQuotaService: CRUD канонической квоты по областям")
class UsageQuotaServiceTest {

    private static final UUID PROVIDER_ID = UUID.randomUUID();

    @Mock
    private LlmQuotaRepository quotaRepository;

    @InjectMocks
    private UsageQuotaService service;

    @Nested
    @DisplayName("форма области: providerId XOR ресурс")
    class ScopeShape {

        @Test
        @DisplayName("providerId один — провайдерская область")
        void providerScope() {
            assertEquals(new ProviderScope(PROVIDER_ID),
                    service.scopeOf(PROVIDER_ID, null, null, null, null));
        }

        @Test
        @DisplayName("providerId вместе с resource — 400")
        void providerWithResourceRejected() {
            assertThrows(BadRequestStatusException.class, () -> service
                    .scopeOf(PROVIDER_ID, UsageResource.TOOL, null, "web", "web_search"));
        }

        @Test
        @DisplayName("ни providerId, ни resource — 400")
        void neitherScopeRejected() {
            assertThrows(BadRequestStatusException.class,
                    () -> service.scopeOf(null, null, null, null, null));
        }

        @Test
        @DisplayName("LLM без назначения — 400")
        void llmWithoutPurposeRejected() {
            assertThrows(BadRequestStatusException.class,
                    () -> service.scopeOf(null, UsageResource.LLM, null, null, null));
        }

        @Test
        @DisplayName("LLM с полями инструмента — 400")
        void llmWithToolFieldsRejected() {
            assertThrows(BadRequestStatusException.class, () -> service
                    .scopeOf(null, UsageResource.LLM, LlmPurpose.CHAT, "web", "web_search"));
        }

        @Test
        @DisplayName("TOOL без имени инструмента — 400")
        void toolWithoutToolNameRejected() {
            assertThrows(BadRequestStatusException.class,
                    () -> service.scopeOf(null, UsageResource.TOOL, null, "web", null));
        }

        @Test
        @DisplayName("TOOL с назначением — 400")
        void toolWithPurposeRejected() {
            assertThrows(BadRequestStatusException.class, () -> service
                    .scopeOf(null, UsageResource.TOOL, LlmPurpose.CHAT, "web", "web_search"));
        }

        @Test
        @DisplayName("LLM и TOOL с полными полями — соответствующие области")
        void resourceScopes() {
            assertEquals(new LlmScope(LlmPurpose.IMAGE),
                    service.scopeOf(null, UsageResource.LLM, LlmPurpose.IMAGE, null, null));
            assertEquals(new ToolScope("web", "web_search"),
                    service.scopeOf(null, UsageResource.TOOL, null, "web", "web_search"));
        }

        @Test
        @DisplayName("область сохранённой строки выводится из её формы")
        void scopeOfStoredRow() {
            assertEquals(new ProviderScope(PROVIDER_ID), service.scopeOf(
                    LlmQuota.builder().llmProviderId(PROVIDER_ID).window(SlidingWindow.DAY).build()));
            assertEquals(new LlmScope(LlmPurpose.CHAT), service.scopeOf(LlmQuota.builder()
                    .resource(UsageResource.LLM).modelPurpose(LlmPurpose.CHAT.name()).build()));
            assertEquals(new ToolScope("web", "web_search"), service.scopeOf(LlmQuota.builder()
                    .resource(UsageResource.TOOL).connectorCode("web").toolName("web_search").build()));
        }
    }

    @Nested
    @DisplayName("создание")
    class Create {

        @Test
        @DisplayName("провайдерская строка: TOTAL без ресурса и назначения")
        void providerRowShape() {
            when(quotaRepository.findAllByLlmProviderId(PROVIDER_ID)).thenReturn(List.of());
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            LlmQuota created = service.create(new ProviderScope(PROVIDER_ID),
                    SlidingWindow.DAY, QuotaMetric.POINTS, 100);

            assertEquals(PROVIDER_ID, created.getLlmProviderId());
            assertEquals(UsageSubjectKind.TOTAL, created.getSubjectKind());
            assertNull(created.getResource());
            assertNull(created.getModelPurpose());
            assertEquals(SlidingWindow.DAY, created.getWindow());
            assertEquals(QuotaMetric.POINTS, created.getMetric());
            assertEquals(100L, created.getLimitAmount());
        }

        @Test
        @DisplayName("LLM-строка: ресурс и назначение, без провайдера")
        void llmRowShape() {
            when(quotaRepository.findAllByResourceAndModelPurpose(UsageResource.LLM, LlmPurpose.IMAGE.name()))
                    .thenReturn(List.of());
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            LlmQuota created = service.create(new LlmScope(LlmPurpose.IMAGE),
                    SlidingWindow.MONTH, QuotaMetric.TOKENS, 5000);

            assertNull(created.getLlmProviderId());
            assertNull(created.getSubjectKind());
            assertEquals(UsageResource.LLM, created.getResource());
            assertEquals(LlmPurpose.IMAGE.name(), created.getModelPurpose());
            assertEquals(QuotaMetric.TOKENS, created.getMetric());
        }

        @Test
        @DisplayName("TOOL-строка: ресурс, коннектор и инструмент, без провайдера")
        void toolRowShape() {
            when(quotaRepository.findAllByResourceAndConnectorCodeAndToolName(
                    UsageResource.TOOL, "web", "web_search")).thenReturn(List.of());
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            LlmQuota created = service.create(new ToolScope("web", "web_search"),
                    SlidingWindow.THREE_HOURS, QuotaMetric.POINTS, 3);

            assertNull(created.getLlmProviderId());
            assertEquals(UsageResource.TOOL, created.getResource());
            assertEquals("web", created.getConnectorCode());
            assertEquals("web_search", created.getToolName());
            assertEquals(SlidingWindow.THREE_HOURS, created.getWindow());
        }

        @Test
        @DisplayName("дубликат области, окна и метрики → 409")
        void duplicateConflicts() {
            when(quotaRepository.findAllByLlmProviderId(PROVIDER_ID)).thenReturn(List.of(
                    LlmQuota.builder().llmProviderId(PROVIDER_ID).subjectKind(UsageSubjectKind.USER)
                            .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(10L).build()));

            assertThrows(ConflictStatusException.class, () -> service.create(
                    new ProviderScope(PROVIDER_ID), SlidingWindow.DAY, QuotaMetric.POINTS, 100));
            verify(quotaRepository, never()).save(any());
        }

        @Test
        @DisplayName("то же окно с другой метрикой — не дубликат")
        void otherMetricIsNotADuplicate() {
            when(quotaRepository.findAllByLlmProviderId(PROVIDER_ID)).thenReturn(List.of(
                    LlmQuota.builder().llmProviderId(PROVIDER_ID).subjectKind(UsageSubjectKind.TOTAL)
                            .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(10L).build()));
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            service.create(new ProviderScope(PROVIDER_ID), SlidingWindow.DAY, QuotaMetric.TOKENS, 100);

            verify(quotaRepository).save(any());
        }

        @Test
        @DisplayName("старая AGENT-строка не считается дубликатом провайдерской квоты")
        void agentRowIsNotADuplicate() {
            when(quotaRepository.findAllByLlmProviderId(PROVIDER_ID)).thenReturn(List.of(
                    LlmQuota.builder().llmProviderId(PROVIDER_ID).subjectKind(UsageSubjectKind.AGENT)
                            .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(1L).build()));
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            service.create(new ProviderScope(PROVIDER_ID), SlidingWindow.DAY, QuotaMetric.POINTS, 100);

            verify(quotaRepository).save(any());
        }

        @Test
        @DisplayName("принимаются все окна, включая трёхчасовое и недельное")
        void everyWindowAccepted() {
            when(quotaRepository.findAllByLlmProviderId(PROVIDER_ID)).thenReturn(List.of());
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            for (SlidingWindow window : SlidingWindow.values()) {
                service.create(new ProviderScope(PROVIDER_ID), window, QuotaMetric.POINTS, 1);
            }
        }
    }

    @Nested
    @DisplayName("листинг, изменение и удаление")
    class Lifecycle {

        @Test
        @DisplayName("провайдерский листинг пропускает старые AGENT-строки")
        void providerListingSkipsAgentRows() {
            LlmQuota total = LlmQuota.builder().id(UUID.randomUUID()).llmProviderId(PROVIDER_ID)
                    .subjectKind(UsageSubjectKind.TOTAL).window(SlidingWindow.DAY).build();
            LlmQuota agent = LlmQuota.builder().id(UUID.randomUUID()).llmProviderId(PROVIDER_ID)
                    .subjectKind(UsageSubjectKind.AGENT).window(SlidingWindow.DAY).build();
            when(quotaRepository.findAllByLlmProviderId(PROVIDER_ID)).thenReturn(List.of(total, agent));

            assertEquals(List.of(total), service.list(new ProviderScope(PROVIDER_ID)));
        }

        @Test
        @DisplayName("листинг ресурсной области читает по форме ресурса")
        void resourceListing() {
            LlmQuota tool = LlmQuota.builder().resource(UsageResource.TOOL).connectorCode("web")
                    .toolName("web_search").build();
            when(quotaRepository.findAllByResourceAndConnectorCodeAndToolName(
                    UsageResource.TOOL, "web", "web_search")).thenReturn(List.of(tool));

            assertEquals(List.of(tool), service.list(new ToolScope("web", "web_search")));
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
            LlmQuota row = LlmQuota.builder().id(quotaId).llmProviderId(PROVIDER_ID)
                    .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(10L).build();
            when(quotaRepository.findById(quotaId)).thenReturn(Optional.of(row));
            when(quotaRepository.save(row)).thenReturn(row);

            LlmQuota updated = service.updateLimit(quotaId, 99);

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
            LlmQuota row = LlmQuota.builder().id(quotaId).llmProviderId(PROVIDER_ID).build();
            when(quotaRepository.findById(quotaId)).thenReturn(Optional.of(row));

            service.delete(quotaId);

            verify(quotaRepository).delete(row);
        }
    }
}
