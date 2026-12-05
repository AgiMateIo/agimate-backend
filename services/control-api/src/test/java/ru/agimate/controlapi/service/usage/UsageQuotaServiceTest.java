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
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.QuotaMetric;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.repositories.UsageQuotaRepository;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageQuotaService: CRUD канонической квоты по областям")
class UsageQuotaServiceTest {

    private static final UUID PROVIDER_ID = UUID.randomUUID();

    @Mock
    private UsageQuotaRepository quotaRepository;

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
                    UsageQuota.builder().providerId(PROVIDER_ID).window(SlidingWindow.DAY).build()));
            assertEquals(new LlmScope(LlmPurpose.CHAT), service.scopeOf(UsageQuota.builder()
                    .resource(UsageResource.LLM).modelPurpose(LlmPurpose.CHAT.name()).build()));
            assertEquals(new ToolScope("web", "web_search"), service.scopeOf(UsageQuota.builder()
                    .resource(UsageResource.TOOL).connectorCode("web").toolName("web_search").build()));
        }
    }

    @Nested
    @DisplayName("создание")
    class Create {

        @Test
        @DisplayName("провайдерская строка: провайдер без ресурса и назначения")
        void providerRowShape() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of());
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UsageQuota created = service.create(new ProviderScope(PROVIDER_ID),
                    SlidingWindow.DAY, QuotaMetric.POINTS, 100);

            assertEquals(PROVIDER_ID, created.getProviderId());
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

            UsageQuota created = service.create(new LlmScope(LlmPurpose.IMAGE),
                    SlidingWindow.MONTH, QuotaMetric.POINTS, 5000);

            assertNull(created.getProviderId());
            assertEquals(UsageResource.LLM, created.getResource());
            assertEquals(LlmPurpose.IMAGE.name(), created.getModelPurpose());
            assertEquals(QuotaMetric.POINTS, created.getMetric());
        }

        @Test
        @DisplayName("токены для ресурсной области — 400, для провайдерской — допустимы")
        void tokenMetricIsProviderOnly() {
            assertThrows(BadRequestStatusException.class, () -> service.create(
                    new LlmScope(LlmPurpose.IMAGE), SlidingWindow.DAY, QuotaMetric.TOKENS, 1000));
            assertThrows(BadRequestStatusException.class, () -> service.create(
                    new ToolScope("web", "web_search"), SlidingWindow.DAY, QuotaMetric.TOKENS, 1000));
            verifyNoInteractions(quotaRepository);
        }

        @Test
        @DisplayName("TOOL-строка: ресурс, коннектор и инструмент, без провайдера")
        void toolRowShape() {
            when(quotaRepository.findAllByResourceAndConnectorCodeAndToolName(
                    UsageResource.TOOL, "web", "web_search")).thenReturn(List.of());
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UsageQuota created = service.create(new ToolScope("web", "web_search"),
                    SlidingWindow.THREE_HOURS, QuotaMetric.POINTS, 3);

            assertNull(created.getProviderId());
            assertEquals(UsageResource.TOOL, created.getResource());
            assertEquals("web", created.getConnectorCode());
            assertEquals("web_search", created.getToolName());
            assertEquals(SlidingWindow.THREE_HOURS, created.getWindow());
        }

        @Test
        @DisplayName("дубликат области, окна и метрики → 409")
        void duplicateConflicts() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(
                    UsageQuota.builder().providerId(PROVIDER_ID)
                            .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(10L).build()));

            assertThrows(ConflictStatusException.class, () -> service.create(
                    new ProviderScope(PROVIDER_ID), SlidingWindow.DAY, QuotaMetric.POINTS, 100));
            verify(quotaRepository, never()).save(any());
        }

        @Test
        @DisplayName("то же окно с другой метрикой — не дубликат")
        void otherMetricIsNotADuplicate() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(
                    UsageQuota.builder().providerId(PROVIDER_ID)
                            .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(10L).build()));
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            service.create(new ProviderScope(PROVIDER_ID), SlidingWindow.DAY, QuotaMetric.TOKENS, 100);

            verify(quotaRepository).save(any());
        }

        @Test
        @DisplayName("принимаются все окна, включая трёхчасовое и недельное")
        void everyWindowAccepted() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of());
            when(quotaRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            for (SlidingWindow window : SlidingWindow.values()) {
                service.create(new ProviderScope(PROVIDER_ID), window, QuotaMetric.POINTS, 1);
            }

            ArgumentCaptor<UsageQuota> saved = ArgumentCaptor.forClass(UsageQuota.class);
            verify(quotaRepository, times(SlidingWindow.values().length)).save(saved.capture());
            assertEquals(List.of(SlidingWindow.values()), saved.getAllValues().stream()
                    .map(UsageQuota::getWindow).toList());
        }

        @Test
        @DisplayName("гонка с параллельным созданием: нарушение уникального ключа → 409, а не 500")
        void concurrentDuplicateConflicts() {
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of());
            when(quotaRepository.save(any()))
                    .thenThrow(new DataIntegrityViolationException("uq_usage_quotas_key"));

            assertThrows(ConflictStatusException.class, () -> service.create(
                    new ProviderScope(PROVIDER_ID), SlidingWindow.DAY, QuotaMetric.POINTS, 100));
        }
    }

    @Nested
    @DisplayName("листинг, изменение и удаление")
    class Lifecycle {

        @Test
        @DisplayName("провайдерский листинг возвращает строки провайдера")
        void providerListing() {
            UsageQuota points = UsageQuota.builder().id(UUID.randomUUID()).providerId(PROVIDER_ID)
                    .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).build();
            UsageQuota tokens = UsageQuota.builder().id(UUID.randomUUID()).providerId(PROVIDER_ID)
                    .window(SlidingWindow.DAY).metric(QuotaMetric.TOKENS).build();
            when(quotaRepository.findAllByProviderId(PROVIDER_ID)).thenReturn(List.of(points, tokens));

            assertEquals(List.of(points, tokens), service.list(new ProviderScope(PROVIDER_ID)));
        }

        @Test
        @DisplayName("листинг ресурсной области читает по форме ресурса")
        void resourceListing() {
            UsageQuota tool = UsageQuota.builder().resource(UsageResource.TOOL).connectorCode("web")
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
            UsageQuota row = UsageQuota.builder().id(quotaId).providerId(PROVIDER_ID)
                    .window(SlidingWindow.DAY).metric(QuotaMetric.POINTS).limitAmount(10L).build();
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

    @Nested
    @DisplayName("замена набора квот назначения")
    class ReplacePurposeQuotas {

        private final LlmScope chat = new LlmScope(LlmPurpose.CHAT);

        @Test
        @DisplayName("меняет лимит существующей строки, удаляет лишнюю, создаёт недостающую")
        void replacesTheWholeSet() {
            UsageQuota changed = quota(SlidingWindow.DAY, QuotaMetric.POINTS, 10);
            UsageQuota removed = quota(SlidingWindow.WEEK, QuotaMetric.POINTS, 20);
            when(quotaRepository.findAllByResourceAndModelPurpose(UsageResource.LLM, "CHAT"))
                    .thenReturn(List.of(changed, removed));
            when(quotaRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

            service.replace(chat, List.of(
                    new UsageQuotaService.QuotaSpec(SlidingWindow.DAY, 99),
                    new UsageQuotaService.QuotaSpec(SlidingWindow.MONTH, 5000)));

            assertEquals(99L, changed.getLimitAmount());
            verify(quotaRepository).deleteAll(List.of(removed));
            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<UsageQuota>> saved = ArgumentCaptor.forClass(List.class);
            verify(quotaRepository).saveAll(saved.capture());
            assertEquals(2, saved.getValue().size());
            UsageQuota created = saved.getValue().get(1);
            assertEquals(UsageResource.LLM, created.getResource());
            assertEquals("CHAT", created.getModelPurpose());
            assertEquals(SlidingWindow.MONTH, created.getWindow());
            assertEquals(QuotaMetric.POINTS, created.getMetric());
            assertEquals(5000L, created.getLimitAmount());
        }

        @Test
        @DisplayName("сохранённая токенная строка назначения удаляется при замене")
        void storedTokenRowIsDropped() {
            UsageQuota tokens = quota(SlidingWindow.DAY, QuotaMetric.TOKENS, 1000);
            when(quotaRepository.findAllByResourceAndModelPurpose(UsageResource.LLM, "CHAT"))
                    .thenReturn(List.of(tokens));
            when(quotaRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

            service.replace(chat, List.of(new UsageQuotaService.QuotaSpec(SlidingWindow.DAY, 99)));

            verify(quotaRepository).deleteAll(List.of(tokens));
        }

        @Test
        @DisplayName("дубль окна в теле — 400, база не трогается")
        void duplicateInRequestIsRejected() {
            assertThrows(BadRequestStatusException.class, () -> service.replace(chat, List.of(
                    new UsageQuotaService.QuotaSpec(SlidingWindow.DAY, 1),
                    new UsageQuotaService.QuotaSpec(SlidingWindow.DAY, 2))));
            verifyNoInteractions(quotaRepository);
        }

        @Test
        @DisplayName("неположительный лимит в теле — 400")
        void nonPositiveLimitIsRejected() {
            assertThrows(BadRequestStatusException.class, () -> service.replace(chat, List.of(
                    new UsageQuotaService.QuotaSpec(SlidingWindow.DAY, 0))));
            verifyNoInteractions(quotaRepository);
        }

        @Test
        @DisplayName("пустой набор удаляет все квоты назначения")
        void emptySetRemovesEverything() {
            UsageQuota first = quota(SlidingWindow.DAY, QuotaMetric.POINTS, 10);
            UsageQuota second = quota(SlidingWindow.MONTH, QuotaMetric.TOKENS, 5000);
            when(quotaRepository.findAllByResourceAndModelPurpose(UsageResource.LLM, "CHAT"))
                    .thenReturn(List.of(first, second));
            when(quotaRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

            service.replace(chat, List.of());

            verify(quotaRepository).deleteAll(List.of(first, second));
        }

        @Test
        @DisplayName("deleteAll снимает все квоты назначения")
        void deleteAllRemovesRows() {
            UsageQuota first = quota(SlidingWindow.DAY, QuotaMetric.POINTS, 10);
            when(quotaRepository.findAllByResourceAndModelPurpose(UsageResource.LLM, "CHAT"))
                    .thenReturn(List.of(first));

            service.deleteAll(chat);

            verify(quotaRepository).deleteAll(List.of(first));
        }

        private UsageQuota quota(SlidingWindow window, QuotaMetric metric, long limit) {
            return UsageQuota.builder()
                    .resource(UsageResource.LLM)
                    .modelPurpose(LlmPurpose.CHAT.name())
                    .window(window)
                    .metric(metric)
                    .limitAmount(limit)
                    .build();
        }
    }
}
