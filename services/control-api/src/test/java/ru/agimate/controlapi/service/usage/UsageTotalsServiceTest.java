package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.SlidingWindow;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.projections.ProviderUsageSumProjection;
import ru.agimate.controlapi.database.projections.UsageSumProjection;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;
import ru.agimate.controlapi.service.usage.QuotaScope.LlmScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ProviderScope;
import ru.agimate.controlapi.service.usage.QuotaScope.ToolScope;
import ru.agimate.controlapi.service.usage.UsageTotalsService.UsageSum;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageTotalsService: полные бакеты плюс точный хвост журнала")
class UsageTotalsServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_ID = UUID.randomUUID();
    private static final UUID PLATFORM_PROVIDER_1 = UUID.randomUUID();
    private static final UUID PLATFORM_PROVIDER_2 = UUID.randomUUID();
    private static final String CONNECTOR_CODE = "web";
    private static final String TOOL_NAME = "web_search";

    @Mock
    private UsageCounterRepository counterRepository;
    @Mock
    private UsageLogRepository logRepository;
    @Mock
    private PlatformLlmProviders platformLlmProviders;

    private UsageTotalsService serviceAt(LocalDateTime now) {
        return new UsageTotalsService(counterRepository, logRepository, platformLlmProviders,
                Clock.fixed(now.toInstant(UTC), UTC));
    }

    private static UsageSumProjection sum(String points, long tokens, long requests) {
        BigDecimal value = new BigDecimal(points);
        return new UsageSumProjection() {
            @Override
            public BigDecimal getPoints() {
                return value;
            }

            @Override
            public long getTokens() {
                return tokens;
            }

            @Override
            public long getRequests() {
                return requests;
            }
        };
    }

    private static ProviderUsageSumProjection providerSum(UUID providerId, String points,
                                                          long tokens, long requests) {
        BigDecimal value = new BigDecimal(points);
        return new ProviderUsageSumProjection() {
            @Override
            public UUID getProviderId() {
                return providerId;
            }

            @Override
            public BigDecimal getPoints() {
                return value;
            }

            @Override
            public long getTokens() {
                return tokens;
            }

            @Override
            public long getRequests() {
                return requests;
            }
        };
    }

    @Nested
    @DisplayName("провайдер: бакеты и хвост журнала")
    class Provider {

        @Test
        @DisplayName("5 часов с началом внутри бакета: бакеты [06:00, 09:00] + журнал [05:30, 06:00)")
        void bucketAndTail() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 10, 30);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 12, 5, 6, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime start = LocalDateTime.of(2026, 12, 5, 5, 30);
            when(counterRepository.sumByProvider(USER_ID, PROVIDER_ID, firstFullBucket, currentBucket))
                    .thenReturn(sum("2.5", 100, 10));
            when(logRepository.sumByProvider(USER_ID, PROVIDER_ID, start, firstFullBucket))
                    .thenReturn(sum("1.5", 40, 4));

            UsageTotalsService.UsageSum totals = serviceAt(now)
                    .totals(new ProviderScope(PROVIDER_ID), USER_ID, SlidingWindow.FIVE_HOURS);

            assertEquals(0, totals.points().compareTo(new BigDecimal("4.0")), totals.points().toString());
            assertEquals(140, totals.tokens());
            assertEquals(14, totals.requests(), "запросы тоже складываются: бакеты + хвост");
            verify(counterRepository).sumByProvider(USER_ID, PROVIDER_ID, firstFullBucket, currentBucket);
            verify(logRepository).sumByProvider(USER_ID, PROVIDER_ID, start, firstFullBucket);
        }

        @Test
        @DisplayName("начало ровно на границе: хвост не читается — только бакеты")
        void alignedStartSkipsTail() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 11, 28, 9, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            when(counterRepository.sumByProvider(USER_ID, PROVIDER_ID, firstFullBucket, currentBucket))
                    .thenReturn(sum("2.5", 100, 0));

            UsageTotalsService.UsageSum totals = serviceAt(now)
                    .totals(new ProviderScope(PROVIDER_ID), USER_ID, SlidingWindow.WEEK);

            assertEquals(0, totals.points().compareTo(new BigDecimal("2.5")), totals.points().toString());
            assertEquals(100, totals.tokens());
            verifyNoInteractions(logRepository);
        }

        @Test
        @DisplayName("7 суток: бакеты до текущего [12:00 28.11, 09:00 05.12] и хвост [10:30, 12:00) 28.11")
        void weekWindowReachesCurrentBucket() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 10, 30);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 11, 28, 12, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime start = LocalDateTime.of(2026, 11, 28, 10, 30);
            when(counterRepository.sumByProvider(USER_ID, PROVIDER_ID, firstFullBucket, currentBucket))
                    .thenReturn(sum("10", 1000, 0));
            when(logRepository.sumByProvider(USER_ID, PROVIDER_ID, start, firstFullBucket))
                    .thenReturn(sum("1", 50, 0));

            UsageTotalsService.UsageSum totals = serviceAt(now)
                    .totals(new ProviderScope(PROVIDER_ID), USER_ID, SlidingWindow.WEEK);

            assertEquals(0, totals.points().compareTo(new BigDecimal("11")), totals.points().toString());
            assertEquals(1050, totals.tokens());
            verify(counterRepository).sumByProvider(USER_ID, PROVIDER_ID, firstFullBucket, currentBucket);
            verify(logRepository).sumByProvider(USER_ID, PROVIDER_ID, start, firstFullBucket);
        }

        @Test
        @DisplayName("провайдерская область не читает платформенных провайдеров")
        void providerScopeDoesNotReadPlatformProviders() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 11, 28, 9, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            when(counterRepository.sumByProvider(USER_ID, PROVIDER_ID, firstFullBucket, currentBucket))
                    .thenReturn(sum("1", 10, 0));

            serviceAt(now).totals(new ProviderScope(PROVIDER_ID), USER_ID, SlidingWindow.WEEK);

            verifyNoInteractions(platformLlmProviders);
        }
    }

    @Nested
    @DisplayName("ресурсные области")
    class Resource {

        @Test
        @DisplayName("LLM: сумма по ресурсу и назначению идёт по включённым провайдерам платформы")
        void llmPurposeSumsPlatformProviders() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 10, 30);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 12, 5, 6, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime start = LocalDateTime.of(2026, 12, 5, 5, 30);
            List<UUID> providers = List.of(PLATFORM_PROVIDER_1, PLATFORM_PROVIDER_2);
            when(platformLlmProviders.enabledProviderIds()).thenReturn(providers);
            when(counterRepository.sumByLlmPurpose(USER_ID, LlmPurpose.CHAT.name(), providers,
                    firstFullBucket, currentBucket)).thenReturn(sum("2", 80, 0));
            when(logRepository.sumByLlmPurpose(USER_ID, LlmPurpose.CHAT.name(), providers,
                    start, firstFullBucket)).thenReturn(sum("1", 20, 0));

            UsageTotalsService.UsageSum totals = serviceAt(now)
                    .totals(new LlmScope(LlmPurpose.CHAT), USER_ID, SlidingWindow.FIVE_HOURS);

            assertEquals(0, totals.points().compareTo(new BigDecimal("3")), totals.points().toString());
            assertEquals(100, totals.tokens());
        }

        @Test
        @DisplayName("LLM без включённых платформенных провайдеров: нули без единого запроса")
        void emptyPlatformProvidersAreZero() {
            when(platformLlmProviders.enabledProviderIds()).thenReturn(List.of());

            UsageTotalsService.UsageSum totals = serviceAt(LocalDateTime.of(2026, 12, 5, 10, 30))
                    .totals(new LlmScope(LlmPurpose.CHAT), USER_ID, SlidingWindow.WEEK);

            assertEquals(0, totals.points().signum());
            assertEquals(0, totals.tokens());
            verifyNoInteractions(counterRepository, logRepository);
        }

        @Test
        @DisplayName("TOOL: бакеты и хвост по коннектору и имени инструмента")
        void toolSumsItsBucketsAndTail() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 10, 30);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 12, 5, 6, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime start = LocalDateTime.of(2026, 12, 5, 5, 30);
            when(counterRepository.sumByTool(USER_ID, CONNECTOR_CODE, TOOL_NAME,
                    firstFullBucket, currentBucket)).thenReturn(sum("2", 0, 0));
            when(logRepository.sumByTool(USER_ID, CONNECTOR_CODE, TOOL_NAME, start, firstFullBucket))
                    .thenReturn(sum("3", 0, 0));

            UsageTotalsService.UsageSum totals = serviceAt(now)
                    .totals(new ToolScope(CONNECTOR_CODE, TOOL_NAME), USER_ID, SlidingWindow.FIVE_HOURS);

            assertEquals(0, totals.points().compareTo(new BigDecimal("5")), totals.points().toString());
            assertEquals(0, totals.tokens());
            verify(counterRepository).sumByTool(USER_ID, CONNECTOR_CODE, TOOL_NAME,
                    firstFullBucket, currentBucket);
            verify(logRepository).sumByTool(USER_ID, CONNECTOR_CODE, TOOL_NAME, start, firstFullBucket);
        }

        @Test
        @DisplayName("хвост не запрашивается, когда окно выровнено — даже для LLM")
        void alignedLlmWindowSkipsTail() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 11, 28, 9, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            List<UUID> providers = List.of(PLATFORM_PROVIDER_1);
            when(platformLlmProviders.enabledProviderIds()).thenReturn(providers);
            when(counterRepository.sumByLlmPurpose(USER_ID, LlmPurpose.CHAT.name(), providers,
                    firstFullBucket, currentBucket)).thenReturn(sum("2", 80, 0));

            UsageTotalsService.UsageSum totals = serviceAt(now)
                    .totals(new LlmScope(LlmPurpose.CHAT), USER_ID, SlidingWindow.WEEK);

            assertEquals(0, totals.points().compareTo(new BigDecimal("2")), totals.points().toString());
            verifyNoInteractions(logRepository);
        }
    }

    @Nested
    @DisplayName("батч по провайдерам для вью")
    class Batch {

        @Test
        @DisplayName("один запрос на бакеты и один на хвост, результат сгруппирован по провайдеру")
        void groupsByProvider() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 10, 30);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 12, 5, 6, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime start = LocalDateTime.of(2026, 12, 5, 5, 30);
            List<UUID> ids = List.of(PROVIDER_ID, PLATFORM_PROVIDER_1);
            when(counterRepository.sumByProviders(USER_ID, ids, UsageResource.LLM,
                    firstFullBucket, currentBucket)).thenReturn(List.of(
                    providerSum(PROVIDER_ID, "2.5", 100, 10),
                    providerSum(PLATFORM_PROVIDER_1, "1", 10, 1)));
            when(logRepository.sumByProviders(USER_ID, ids, UsageResource.LLM,
                    start, firstFullBucket)).thenReturn(List.of(
                    providerSum(PROVIDER_ID, "1.5", 40, 4)));

            Map<UUID, UsageSum> totals = serviceAt(now)
                    .totalsByProvider(USER_ID, ids, SlidingWindow.FIVE_HOURS);

            assertEquals(0, totals.get(PROVIDER_ID).points().compareTo(new BigDecimal("4.0")),
                    totals.get(PROVIDER_ID).points().toString());
            assertEquals(140, totals.get(PROVIDER_ID).tokens());
            assertEquals(14, totals.get(PROVIDER_ID).requests());
            assertEquals(0, totals.get(PLATFORM_PROVIDER_1).points().compareTo(BigDecimal.ONE));
            assertEquals(10, totals.get(PLATFORM_PROVIDER_1).tokens());
            assertEquals(1, totals.get(PLATFORM_PROVIDER_1).requests());
            verify(counterRepository).sumByProviders(USER_ID, ids, UsageResource.LLM,
                    firstFullBucket, currentBucket);
            verify(logRepository).sumByProviders(USER_ID, ids, UsageResource.LLM, start, firstFullBucket);
        }

        @Test
        @DisplayName("провайдер без строк присутствует нулём, а не null")
        void providerWithoutRowsIsZero() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 11, 28, 9, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            List<UUID> ids = List.of(PROVIDER_ID, PLATFORM_PROVIDER_1);
            when(counterRepository.sumByProviders(USER_ID, ids, UsageResource.LLM,
                    firstFullBucket, currentBucket)).thenReturn(List.of());

            Map<UUID, UsageSum> totals = serviceAt(now)
                    .totalsByProvider(USER_ID, ids, SlidingWindow.WEEK);

            assertEquals(0, totals.get(PLATFORM_PROVIDER_1).points().signum());
            assertEquals(0, totals.get(PLATFORM_PROVIDER_1).tokens());
            assertEquals(0, totals.get(PLATFORM_PROVIDER_1).requests());
            verifyNoInteractions(logRepository);
        }

        @Test
        @DisplayName("пустой список провайдеров — пустая карта без единого запроса")
        void emptyIdsNeedNoQuery() {
            Map<UUID, UsageSum> totals = serviceAt(LocalDateTime.of(2026, 12, 5, 10, 30))
                    .totalsByProvider(USER_ID, List.of(), SlidingWindow.WEEK);

            assertEquals(Map.of(), totals);
            verifyNoInteractions(counterRepository, logRepository);
        }

        @Test
        @DisplayName("выровненное окно — только бакеты, хвост не читается")
        void alignedSkipsTail() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime firstFullBucket = LocalDateTime.of(2026, 11, 28, 9, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            List<UUID> ids = List.of(PROVIDER_ID);
            when(counterRepository.sumByProviders(USER_ID, ids, UsageResource.LLM,
                    firstFullBucket, currentBucket)).thenReturn(List.of(
                    providerSum(PROVIDER_ID, "2", 20, 2)));

            Map<UUID, UsageSum> totals = serviceAt(now)
                    .totalsByProvider(USER_ID, ids, SlidingWindow.WEEK);

            assertEquals(0, totals.get(PROVIDER_ID).points().compareTo(new BigDecimal("2")));
            verifyNoInteractions(logRepository);
        }
    }
}
