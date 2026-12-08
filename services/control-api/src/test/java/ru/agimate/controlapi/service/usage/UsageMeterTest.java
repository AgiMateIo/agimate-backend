package ru.agimate.controlapi.service.usage;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.PricingMode;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.LlmProviderRepository;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;
import ru.agimate.controlapi.service.SystemSkillBootstrap;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UsageMeter: идемпотентный журнал, строка баланса на каждое окно")
class UsageMeterTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 10, 37, 12);
    private static final ZoneOffset UTC = ZoneOffset.UTC;

    private static final String CALL_ID = "wf-llm-1";
    private static final String MODEL = "gpt-5-mini";
    private static final UUID RUN_ID = UUID.randomUUID();
    private static final UUID AGENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_ID = UUID.randomUUID();
    private static final UUID TOOL_CALL_ID = UUID.randomUUID();
    private static final UUID CONNECTION_ID = UUID.randomUUID();
    private static final String CONNECTOR_CODE = "telegram";
    private static final String TOOL_NAME = "send_message";

    @Mock
    private UsageLogRepository logRepository;
    @Mock
    private UsageBalanceRepository balanceRepository;
    @Mock
    private UsageWindowService windowService;
    @Mock
    private LlmProviderRepository providerRepository;
    @Mock
    private LlmPricer llmPricer;
    @Mock
    private ToolPricer toolPricer;
    @Mock
    private MoneyToPoints moneyToPoints;

    private final UsageProperties properties = new UsageProperties();

    private UsageMeter meter;

    @BeforeEach
    void setUp() {
        properties.setRubPerUsd(new BigDecimal("90"));
        meter = new UsageMeter(logRepository, balanceRepository, windowService, providerRepository,
                llmPricer, toolPricer, moneyToPoints, properties, Clock.fixed(NOW.toInstant(UTC), UTC));
        // The ordinary charge runs on a provider the user owns; the payer tests override this.
        lenient().when(providerRepository.findById(PROVIDER_ID))
                .thenReturn(Optional.of(providerOwnedBy(USER_ID)));
        // A charge lands in an open window; the late-charge test overrides the anchors.
        lenient().when(windowService.open(eq(USER_ID), any(), any()))
                .thenReturn(new UsageWindowService.Anchors(NOW, NOW));
    }

    @Nested
    @DisplayName("журнал и баланс")
    class JournalAndBalance {

        @Test
        @DisplayName("новый call_id: строка журнала и по строке на каждое окно, время из часов метчика")
        void newCallInsertsJournalAndIncrementsBalances() {
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            journalInsertReturns(1);

            boolean duplicate = meter.recordLlm(llmReport(null, null));

            assertFalse(duplicate);
            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.USER);
            verifyLlmBalances(150L, new BigDecimal("1.500000"), UsagePayer.USER);
        }

        @Test
        @DisplayName("повтор call_id: вставка вернула 0 — ни журнала, ни баланса, окно не трогается")
        void duplicateCallSkipsBalances() {
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            journalInsertReturns(0);

            boolean duplicate = meter.recordLlm(llmReport(null, null));

            assertTrue(duplicate);
            verifyNoInteractions(windowService, balanceRepository);
        }

        @Test
        @DisplayName("явная метка вызова сильнее часов метчика для журнала и обоих окон")
        void reportTimestampWinsOverClock() {
            LocalDateTime yesterday = LocalDateTime.of(2026, 12, 4, 23, 59, 30);
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            when(windowService.open(USER_ID, yesterday, NOW))
                    .thenReturn(new UsageWindowService.Anchors(yesterday, yesterday));
            journalInsertReturns(1);

            meter.recordLlm(llmReport(null, yesterday));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, yesterday, UsagePayer.USER);
            verifyLlmBalances(150L, new BigDecimal("1.500000"), UsagePayer.USER);
        }

        @Test
        @DisplayName("cache_write null не входит в токены баланса")
        void nullCacheWriteAddsNoTokens() {
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            journalInsertReturns(1);

            meter.recordLlm(llmReport(100, 20, 50, null, null, null));

            verifyLlmBalances(120L, new BigDecimal("1.500000"), UsagePayer.USER);
        }
    }

    @Nested
    @DisplayName("окна")
    class Windows {

        @Test
        @DisplayName("списание пишет по строке на каждое окно, ключи различаются только window")
        void chargeWritesOneRowPerWindow() {
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            journalInsertReturns(1);

            meter.recordLlm(llmReport(null, null));

            ArgumentCaptor<UsageWindowKind> windows = ArgumentCaptor.forClass(UsageWindowKind.class);
            verify(balanceRepository, times(2)).upsert(eq(USER_ID), windows.capture(),
                    eq(UsagePayer.USER), eq(PROVIDER_ID), eq(UsageResource.LLM),
                    eq(LlmPurpose.CHAT.name()), isNull(), isNull(), eq(new BigDecimal("1.500000")),
                    eq(150L), eq(1), eq(NOW));
            assertEquals(List.of(UsageWindowKind.FIVE_HOURS, UsageWindowKind.WEEK),
                    windows.getAllValues());
        }

        @Test
        @DisplayName("позднее списание: пятичасовое окно пропущено, недельное получает строку")
        void lateChargeSkipsTheFiveHourWindow() {
            LocalDateTime occurredAt = NOW.minusHours(2);
            LocalDateTime fiveHoursAnchor = NOW.minusHours(1);
            LocalDateTime weekAnchor = NOW.minusDays(3);
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            when(windowService.open(USER_ID, occurredAt, NOW))
                    .thenReturn(new UsageWindowService.Anchors(fiveHoursAnchor, weekAnchor));
            journalInsertReturns(1);

            meter.recordLlm(llmReport(null, occurredAt));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, occurredAt, UsagePayer.USER);
            verify(balanceRepository, never()).upsert(eq(USER_ID),
                    eq(UsageWindowKind.FIVE_HOURS), any(), any(), any(), any(), any(), any(),
                    any(), anyLong(), anyInt(), any());
            verify(balanceRepository).upsert(USER_ID, UsageWindowKind.WEEK, UsagePayer.USER,
                    PROVIDER_ID, UsageResource.LLM, LlmPurpose.CHAT.name(), null, null,
                    new BigDecimal("1.500000"), 150L, 1, NOW);
        }

        @Test
        @DisplayName("списание старше обоих якорей: только журнал, ни одной строки баланса")
        void chargeOlderThanBothAnchorsWritesJournalOnly() {
            LocalDateTime occurredAt = NOW.minusDays(10);
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            when(windowService.open(USER_ID, occurredAt, NOW))
                    .thenReturn(new UsageWindowService.Anchors(NOW.minusHours(1), NOW.minusDays(3)));
            journalInsertReturns(1);

            boolean duplicate = meter.recordLlm(llmReport(null, occurredAt));

            assertFalse(duplicate);
            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, occurredAt, UsagePayer.USER);
            verifyNoInteractions(balanceRepository);
        }

        @Test
        @DisplayName("списание, сдвинувшее окно, попадает в новое окно")
        void resetOpeningChargeLandsInTheNewWindow() {
            LocalDateTime occurredAt = NOW.minusMinutes(5);
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            when(windowService.open(USER_ID, occurredAt, NOW))
                    .thenReturn(new UsageWindowService.Anchors(occurredAt, occurredAt));
            journalInsertReturns(1);

            meter.recordLlm(llmReport(null, occurredAt));

            verifyLlmBalances(150L, new BigDecimal("1.500000"), UsagePayer.USER);
        }

        @Test
        @DisplayName("отчёт без occurredAt получает один now — журнал и якорь совпадают")
        void reportWithoutOccurredAtUsesOneNow() {
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            journalInsertReturns(1);
            UsageMeter ticking = new UsageMeter(logRepository, balanceRepository, windowService,
                    providerRepository, llmPricer, toolPricer, moneyToPoints, properties,
                    new TickingClock(NOW));

            ticking.recordLlm(llmReport(null, null));

            ArgumentCaptor<LocalDateTime> journalAt = ArgumentCaptor.forClass(LocalDateTime.class);
            verify(logRepository).insertCharge(anyString(), any(), any(), any(), any(), any(),
                    anyInt(), anyInt(), any(), any(), anyString(), any(), any(), any(), any(),
                    any(), any(), any(), any(), journalAt.capture(), any());
            ArgumentCaptor<LocalDateTime> openedAt = ArgumentCaptor.forClass(LocalDateTime.class);
            ArgumentCaptor<LocalDateTime> writeAt = ArgumentCaptor.forClass(LocalDateTime.class);
            verify(windowService).open(eq(USER_ID), openedAt.capture(), writeAt.capture());

            assertEquals(NOW, journalAt.getValue());
            assertEquals(journalAt.getValue(), openedAt.getValue());
            assertEquals(openedAt.getValue(), writeAt.getValue());
        }

        @Test
        @DisplayName("первое списание задаёт якорь моментом списания, а не часами метчика")
        void firstChargeAnchorsAtItsOccurredAt() {
            LocalDateTime occurredAt = NOW.minusMinutes(5);
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            when(windowService.open(USER_ID, occurredAt, NOW))
                    .thenReturn(new UsageWindowService.Anchors(occurredAt, occurredAt));
            journalInsertReturns(1);

            meter.recordLlm(llmReport(null, occurredAt));

            verify(windowService).open(USER_ID, occurredAt, NOW);
            verifyLlmBalances(150L, new BigDecimal("1.500000"), UsagePayer.USER);
        }
    }

    @Nested
    @DisplayName("цена LLM")
    class LlmPriceMode {

        @Test
        @DisplayName("факт провайдера: очки из MoneyToPoints, режим REPORTED, сумма и курс записаны")
        void reportedCostWins() {
            BigDecimal costRub = new BigDecimal("90");
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            when(moneyToPoints.reported(costRub)).thenReturn(Optional.of(Points.of(new BigDecimal("100"))));
            journalInsertReturns(1);

            meter.recordLlm(llmReport(costRub, null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("100.000000"), PricingMode.REPORTED,
                    costRub, new BigDecimal("90"), NOW, UsagePayer.USER);
            verifyLlmBalances(150L, new BigDecimal("100.000000"), UsagePayer.USER);
        }

        @Test
        @DisplayName("факт без курса: сумма записана, курс пуст, очки и режим от прайсера")
        void unusableConversionKeepsEstimateButStoresCost() {
            BigDecimal costRub = new BigDecimal("90");
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE_FALLBACK));
            when(moneyToPoints.reported(costRub)).thenReturn(Optional.empty());
            journalInsertReturns(1);

            meter.recordLlm(llmReport(costRub, null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE_FALLBACK,
                    costRub, null, NOW, UsagePayer.USER);
        }

        @Test
        @DisplayName("режим ESTIMATE_FALLBACK прайсера доходит до журнала без суммы")
        void fallbackModePassesThrough() {
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE_FALLBACK));
            journalInsertReturns(1);

            meter.recordLlm(llmReport(null, null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE_FALLBACK,
                    null, null, NOW, UsagePayer.USER);
        }
    }

    @Nested
    @DisplayName("недоверенный отчёт работника")
    class UntrustedReport {

        @Test
        @DisplayName("отрицательная сумма — не факт: режим прайсера, cost_rub пуст")
        void negativeReportedCostFallsBackToEstimate() {
            estimateWithInsert();

            meter.recordLlm(llmReport(new BigDecimal("-90"), null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.USER);
            verifyNoInteractions(moneyToPoints);
        }

        @Test
        @DisplayName("нулевая сумма — не факт: бесплатный вызов не подменяет оценку")
        void zeroReportedCostFallsBackToEstimate() {
            estimateWithInsert();

            meter.recordLlm(llmReport(BigDecimal.ZERO, null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.USER);
            verifyNoInteractions(moneyToPoints);
        }

        @Test
        @DisplayName("сумма выше MAX_REPORTED_COST_RUB — не цена")
        void overBoundReportedCostFallsBackToEstimate() {
            estimateWithInsert();

            meter.recordLlm(llmReport(LlmUsageReport.MAX_REPORTED_COST_RUB.add(BigDecimal.ONE), null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.USER);
            verifyNoInteractions(moneyToPoints);
        }

        @Test
        @DisplayName("сумма с мантиссой длиннее 30 знаков — не цена")
        void overPreciseReportedCostFallsBackToEstimate() {
            estimateWithInsert();

            meter.recordLlm(llmReport(new BigDecimal("1." + "0".repeat(29) + "1"), null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.USER);
            verifyNoInteractions(moneyToPoints);
        }

        @Test
        @DisplayName("сумма со шкалой вне ±12 — не цена (огромный отрицательный показатель степени)")
        void absurdScaleReportedCostFallsBackToEstimate() {
            estimateWithInsert();

            meter.recordLlm(llmReport(new BigDecimal("1e-999999999"), null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.USER);
            verifyNoInteractions(moneyToPoints);
        }

        @Test
        @DisplayName("сумма ровно на верхней границе — ещё цена")
        void costAtTheBoundIsAccepted() {
            BigDecimal max = LlmUsageReport.MAX_REPORTED_COST_RUB;
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            when(moneyToPoints.reported(max)).thenReturn(Optional.of(Points.of(new BigDecimal("100"))));
            journalInsertReturns(1);

            meter.recordLlm(llmReport(max, null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("100.000000"), PricingMode.REPORTED,
                    max, new BigDecimal("90"), NOW, UsagePayer.USER);
        }

        @Test
        @DisplayName("отрицательные токены обнуляются и в журнале, и в балансе")
        void negativeTokensAreClampedToZero() {
            estimateWithInsert();

            meter.recordLlm(llmReport(-100, -20, -50, -30, null, null));

            verifyLlmJournal(0, 0, 0, 0, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.USER);
            verifyLlmBalances(0L, new BigDecimal("1.500000"), UsagePayer.USER);
        }

        private void estimateWithInsert() {
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            journalInsertReturns(1);
        }
    }

    @Nested
    @DisplayName("тул-вызов")
    class ToolCall {

        @Test
        @DisplayName("тариф: ключ tool:, ресурс TOOL, connection_id из строки, токенов нет")
        void pricedToolWritesJournalAndBalances() {
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME))
                    .thenReturn(new ToolPrice(Points.of(new BigDecimal("2.5")), PricingMode.ESTIMATE));
            journalInsertReturns(1);

            boolean duplicate = meter.recordTool(toolReport(CONNECTION_ID.toString(), null));

            assertFalse(duplicate);
            verifyToolJournal(CONNECTION_ID, new BigDecimal("2.500000"), NOW);
            verifyToolBalances(new BigDecimal("2.500000"));
        }

        @Test
        @DisplayName("явная метка тул-вызова сильнее часов метчика для журнала и окон")
        void toolTimestampWinsOverClock() {
            LocalDateTime yesterday = LocalDateTime.of(2026, 12, 4, 10, 30, 15);
            pricedToolWithReturnsOne();
            when(windowService.open(USER_ID, yesterday, NOW))
                    .thenReturn(new UsageWindowService.Anchors(yesterday, yesterday));

            meter.recordTool(toolReport(null, yesterday));

            verifyToolJournal(null, new BigDecimal("2.500000"), yesterday);
            verifyToolBalances(new BigDecimal("2.500000"));
        }

        @Test
        @DisplayName("бесплатный тул: ни журнала, ни баланса")
        void freeToolWritesNothing() {
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME))
                    .thenReturn(new ToolPrice(Points.ZERO, PricingMode.FREE));

            boolean duplicate = meter.recordTool(toolReport(null, null));

            assertFalse(duplicate);
            verifyNoInteractions(logRepository, balanceRepository, windowService);
        }

        @Test
        @DisplayName("нулевая цена с режимом ESTIMATE тоже не пишется")
        void zeroPricedToolWritesNothing() {
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME))
                    .thenReturn(new ToolPrice(Points.ZERO, PricingMode.ESTIMATE));

            boolean duplicate = meter.recordTool(toolReport(null, null));

            assertFalse(duplicate);
            verifyNoInteractions(logRepository, balanceRepository, windowService);
        }

        @Test
        @DisplayName("невалидный connection_id сохраняется как null")
        void invalidConnectionIdBecomesNull() {
            pricedToolWithReturnsOne();

            meter.recordTool(toolReport("not-a-uuid", null));

            verifyToolJournal(null, new BigDecimal("2.500000"), NOW);
        }

        @Test
        @DisplayName("пустой connection_id сохраняется как null")
        void blankConnectionIdBecomesNull() {
            pricedToolWithReturnsOne();

            meter.recordTool(toolReport("  ", null));

            verifyToolJournal(null, new BigDecimal("2.500000"), NOW);
        }

        private void pricedToolWithReturnsOne() {
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME))
                    .thenReturn(new ToolPrice(Points.of(new BigDecimal("2.5")), PricingMode.ESTIMATE));
            journalInsertReturns(1);
        }
    }

    @Nested
    @DisplayName("плательщик")
    class Payer {

        @Test
        @DisplayName("LLM на провайдере системного пользователя — payer PLATFORM")
        void platformProviderIsPaidByTheOperator() {
            when(providerRepository.findById(PROVIDER_ID))
                    .thenReturn(Optional.of(providerOwnedBy(SystemSkillBootstrap.SYSTEM_USER_ID)));
            estimateWithInsert();

            meter.recordLlm(llmReport(null, null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.PLATFORM);
            verifyLlmBalances(150L, new BigDecimal("1.500000"), UsagePayer.PLATFORM);
        }

        @Test
        @DisplayName("LLM на провайдере пользователя — payer USER")
        void userProviderIsPaidByTheUser() {
            estimateWithInsert();

            meter.recordLlm(llmReport(null, null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.USER);
            verifyLlmBalances(150L, new BigDecimal("1.500000"), UsagePayer.USER);
        }

        @Test
        @DisplayName("провайдер удалён между вызовом и отчётом — payer USER")
        void deletedProviderFallsBackToTheUser() {
            when(providerRepository.findById(PROVIDER_ID)).thenReturn(Optional.empty());
            estimateWithInsert();

            meter.recordLlm(llmReport(null, null));

            verifyLlmJournal(100, 20, 50, 30, new BigDecimal("1.500000"), PricingMode.ESTIMATE,
                    null, null, NOW, UsagePayer.USER);
            verifyLlmBalances(150L, new BigDecimal("1.500000"), UsagePayer.USER);
        }

        @Test
        @DisplayName("платный инструмент — всегда payer PLATFORM, провайдер не читается")
        void chargedToolIsPaidByTheOperator() {
            when(toolPricer.toolPrice(CONNECTOR_CODE, TOOL_NAME))
                    .thenReturn(new ToolPrice(Points.of(new BigDecimal("2.5")), PricingMode.ESTIMATE));
            journalInsertReturns(1);

            meter.recordTool(toolReport(CONNECTION_ID.toString(), null));

            verifyToolJournal(CONNECTION_ID, new BigDecimal("2.500000"), NOW);
            verify(providerRepository, never()).findById(any());
        }

        private void estimateWithInsert() {
            when(llmPricer.llmPrice(PROVIDER_ID, MODEL)).thenReturn(price(PricingMode.ESTIMATE));
            journalInsertReturns(1);
        }
    }

    private static LlmProvider providerOwnedBy(UUID userId) {
        return LlmProvider.builder().userId(userId).build();
    }

    private static LlmPrice price(PricingMode mode) {
        return new LlmPrice(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                new BigDecimal("1.5"), mode);
    }

    private static LlmUsageReport llmReport(BigDecimal reportedCostRub, LocalDateTime occurredAt) {
        return llmReport(100, 20, 50, 30, reportedCostRub, occurredAt);
    }

    private static LlmUsageReport llmReport(int input, int output, Integer cacheRead, Integer cacheWrite,
                                            BigDecimal reportedCostRub, LocalDateTime occurredAt) {
        return new LlmUsageReport(CALL_ID, RUN_ID, AGENT_ID, USER_ID, PROVIDER_ID, MODEL,
                LlmPurpose.CHAT, input, output, cacheRead, cacheWrite, reportedCostRub, occurredAt);
    }

    private static ToolUsageReport toolReport(String connectionId, LocalDateTime occurredAt) {
        return new ToolUsageReport(TOOL_CALL_ID, USER_ID, AGENT_ID, RUN_ID, connectionId,
                CONNECTOR_CODE, TOOL_NAME, occurredAt);
    }

    private void journalInsertReturns(int inserted) {
        when(logRepository.insertCharge(anyString(), any(), any(), any(), any(), any(),
                anyInt(), anyInt(), any(), any(), anyString(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any())).thenReturn(inserted);
    }

    private void verifyLlmJournal(int input, int output, Integer cacheRead, Integer cacheWrite,
                                  BigDecimal points, PricingMode mode, BigDecimal costRub,
                                  BigDecimal rubPerUsd, LocalDateTime occurredAt, UsagePayer payer) {
        verify(logRepository).insertCharge(
                eq(CALL_ID), eq(RUN_ID), eq(AGENT_ID), eq(USER_ID), eq(PROVIDER_ID), eq(MODEL),
                eq(input), eq(output), eq(cacheRead), eq(cacheWrite),
                eq("LLM"), eq(LlmPurpose.CHAT.name()), isNull(), isNull(), isNull(),
                eq(points), eq(mode.name()), eqNullable(costRub), eqNullable(rubPerUsd),
                eq(occurredAt), eq(payer.name()));
    }

    private void verifyLlmBalances(long tokens, BigDecimal points, UsagePayer payer) {
        for (UsageWindowKind window : UsageWindowKind.values()) {
            verify(balanceRepository).upsert(USER_ID, window, payer, PROVIDER_ID, UsageResource.LLM,
                    LlmPurpose.CHAT.name(), null, null, points, tokens, 1, NOW);
        }
    }

    private void verifyToolBalances(BigDecimal points) {
        for (UsageWindowKind window : UsageWindowKind.values()) {
            verify(balanceRepository).upsert(USER_ID, window, UsagePayer.PLATFORM, null,
                    UsageResource.TOOL, null, CONNECTOR_CODE, TOOL_NAME, points, 0L, 1, NOW);
        }
    }

    private void verifyToolJournal(UUID connectionId, BigDecimal points, LocalDateTime occurredAt) {
        verify(logRepository).insertCharge(
                eq(UsageCallIds.tool(TOOL_CALL_ID)), eq(RUN_ID), eq(AGENT_ID), eq(USER_ID),
                isNull(), isNull(), eq(0), eq(0), isNull(), isNull(),
                eq("TOOL"), isNull(), eq(CONNECTOR_CODE), eq(TOOL_NAME), eqNullable(connectionId),
                eq(points), eq(PricingMode.ESTIMATE.name()), isNull(), isNull(), eq(occurredAt),
                eq(UsagePayer.PLATFORM.name()));
    }

    private static <T> T eqNullable(T value) {
        return value == null ? isNull() : eq(value);
    }

    /** Advances one second per read, so a second clock read cannot hide behind a fixed instant. */
    private static final class TickingClock extends Clock {

        private final LocalDateTime start;
        private int reads;

        private TickingClock(LocalDateTime start) {
            this.start = start;
        }

        @Override
        public ZoneId getZone() {
            return UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return start.plusSeconds(reads++).toInstant(UTC);
        }
    }
}
