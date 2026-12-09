package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.UsageBalance;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsagePayer;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.repositories.UsageBalanceRepository;
import ru.agimate.controlapi.service.usage.UsageWindowService;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.PlanUsage;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.Row;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.WindowSum;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PlanTotalsService: оба окна плана из строк баланса")
class PlanTotalsServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID PROVIDER_A = UUID.randomUUID();
    private static final UUID PROVIDER_B = UUID.randomUUID();
    private static final String WEB = "web";
    private static final String WEB_SEARCH = "web_search";

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 10, 30);
    private static final LocalDateTime FIVE_ANCHOR = NOW.minusHours(2);
    private static final LocalDateTime WEEK_ANCHOR = NOW.minusDays(3);

    @Mock
    private UsageBalanceRepository balanceRepository;
    @Mock
    private UsageWindowService windowService;

    private PlanTotalsService serviceAt(LocalDateTime now) {
        return new PlanTotalsService(balanceRepository, windowService,
                Clock.fixed(now.toInstant(UTC), UTC));
    }

    private static UsageBalance balance(UsageWindowKind window, UsagePayer payer, UUID providerId,
                                        UsageResource resource, String modelPurpose,
                                        String connectorCode, String toolName, String points,
                                        int requests) {
        return UsageBalance.builder()
                .window(window)
                .payer(payer)
                .providerId(providerId)
                .resource(resource)
                .modelPurpose(modelPurpose)
                .connectorCode(connectorCode)
                .toolName(toolName)
                .points(new BigDecimal(points))
                .requests(requests)
                .build();
    }

    private static WindowState active(LocalDateTime anchor, UsageWindowKind kind) {
        return new WindowState(anchor, anchor.plus(kind.duration()), true);
    }

    private static Map<UsageWindowKind, WindowState> bothActive() {
        return Map.of(
                UsageWindowKind.FIVE_HOURS, active(FIVE_ANCHOR, UsageWindowKind.FIVE_HOURS),
                UsageWindowKind.WEEK, active(WEEK_ANCHOR, UsageWindowKind.WEEK));
    }

    private static Row rowOf(PlanUsage usage, SliceKey key) {
        return usage.rows().stream().filter(row -> row.key().equals(key)).findFirst().orElseThrow();
    }

    private static void assertPoints(String expected, BigDecimal actual) {
        assertEquals(0, actual.compareTo(new BigDecimal(expected)), actual.toString());
    }

    private static void assertWindow(PlanUsage usage, UsageWindowKind window, String points, long calls) {
        WindowSum sum = usage.windows().get(window);
        assertPoints(points, sum.points());
        assertEquals(calls, sum.calls());
    }

    @Nested
    @DisplayName("слияние строк")
    class Merge {

        @Test
        @DisplayName("строки двух провайдеров сливаются в один разрез")
        void rowsOfTwoProvidersMergeOnOneSlice() {
            when(windowService.states(USER_ID, NOW)).thenReturn(bothActive());
            when(balanceRepository.findByUserIdAndPayerOrderByWindow(USER_ID, UsagePayer.PLATFORM))
                    .thenReturn(List.of(
                            balance(UsageWindowKind.WEEK, UsagePayer.PLATFORM, PROVIDER_A,
                                    UsageResource.LLM, "CHAT", null, null, "10", 12),
                            balance(UsageWindowKind.WEEK, UsagePayer.PLATFORM, PROVIDER_B,
                                    UsageResource.LLM, "CHAT", null, null, "5", 2)));

            PlanUsage usage = serviceAt(NOW).totals(USER_ID);

            assertEquals(1, usage.rows().size(), "один и тот же разрез — одна строка");
            Row llm = rowOf(usage, SliceKey.llm(LlmPurpose.CHAT));
            assertPoints("15", llm.points(UsageWindowKind.WEEK));
            assertEquals(14, llm.calls(UsageWindowKind.WEEK));
            assertWindow(usage, UsageWindowKind.WEEK, "15", 14);
        }

        @Test
        @DisplayName("BYOK не входит в план: читаются только строки PLATFORM")
        void byokRowsAreNotRead() {
            when(windowService.states(USER_ID, NOW)).thenReturn(bothActive());
            when(balanceRepository.findByUserIdAndPayerOrderByWindow(USER_ID, UsagePayer.PLATFORM))
                    .thenReturn(List.of());

            serviceAt(NOW).totals(USER_ID);

            verify(balanceRepository).findByUserIdAndPayerOrderByWindow(USER_ID, UsagePayer.PLATFORM);
        }

        @Test
        @DisplayName("сумма окон — сумма разрезов")
        void windowTotalsAreTheSumOfRows() {
            when(windowService.states(USER_ID, NOW)).thenReturn(bothActive());
            when(balanceRepository.findByUserIdAndPayerOrderByWindow(USER_ID, UsagePayer.PLATFORM))
                    .thenReturn(List.of(
                            balance(UsageWindowKind.FIVE_HOURS, UsagePayer.PLATFORM, PROVIDER_A,
                                    UsageResource.LLM, "CHAT", null, null, "2", 3),
                            balance(UsageWindowKind.FIVE_HOURS, UsagePayer.PLATFORM, null,
                                    UsageResource.TOOL, null, WEB, WEB_SEARCH, "5", 2),
                            balance(UsageWindowKind.WEEK, UsagePayer.PLATFORM, PROVIDER_A,
                                    UsageResource.LLM, "CHAT", null, null, "10", 12),
                            balance(UsageWindowKind.WEEK, UsagePayer.PLATFORM, null,
                                    UsageResource.TOOL, null, WEB, WEB_SEARCH, "7", 4)));

            PlanUsage usage = serviceAt(NOW).totals(USER_ID);

            assertEquals(2, usage.rows().size());
            assertWindow(usage, UsageWindowKind.FIVE_HOURS, "7", 5);
            assertWindow(usage, UsageWindowKind.WEEK, "17", 16);
        }

        @Test
        @DisplayName("нет строк — нули по обоим окнам и пустой список разрезов")
        void noRowsIsZero() {
            when(windowService.states(USER_ID, NOW)).thenReturn(bothActive());
            when(balanceRepository.findByUserIdAndPayerOrderByWindow(USER_ID, UsagePayer.PLATFORM))
                    .thenReturn(List.of());

            PlanUsage usage = serviceAt(NOW).totals(USER_ID);

            assertTrue(usage.rows().isEmpty());
            assertWindow(usage, UsageWindowKind.FIVE_HOURS, "0", 0);
            assertWindow(usage, UsageWindowKind.WEEK, "0", 0);
            assertPoints("0", usage.points(UsageWindowKind.WEEK, key -> true));
        }
    }

    @Test
    @DisplayName("истёкшее окно не учитывается: его трата не продолжает блокировать")
    void inactiveWindowContributesNothing() {
        when(windowService.states(USER_ID, NOW)).thenReturn(Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowState(null, null, false),
                UsageWindowKind.WEEK, active(WEEK_ANCHOR, UsageWindowKind.WEEK)));
        when(balanceRepository.findByUserIdAndPayerOrderByWindow(USER_ID, UsagePayer.PLATFORM))
                .thenReturn(List.of(
                        balance(UsageWindowKind.FIVE_HOURS, UsagePayer.PLATFORM, PROVIDER_A,
                                UsageResource.LLM, "CHAT", null, null, "100", 40),
                        balance(UsageWindowKind.WEEK, UsagePayer.PLATFORM, PROVIDER_A,
                                UsageResource.LLM, "CHAT", null, null, "5", 2)));

        PlanUsage usage = serviceAt(NOW).totals(USER_ID);

        assertWindow(usage, UsageWindowKind.FIVE_HOURS, "0", 0);
        assertWindow(usage, UsageWindowKind.WEEK, "5", 2);
        Row llm = rowOf(usage, SliceKey.llm(LlmPurpose.CHAT));
        assertPoints("0", llm.points(UsageWindowKind.FIVE_HOURS));
    }

    @Test
    @DisplayName("points(window, predicate) суммирует только подходящие разрезы")
    void pointsFiltersBySlice() {
        when(windowService.states(USER_ID, NOW)).thenReturn(bothActive());
        when(balanceRepository.findByUserIdAndPayerOrderByWindow(USER_ID, UsagePayer.PLATFORM))
                .thenReturn(List.of(
                        balance(UsageWindowKind.FIVE_HOURS, UsagePayer.PLATFORM, PROVIDER_A,
                                UsageResource.LLM, "CHAT", null, null, "1", 1),
                        balance(UsageWindowKind.FIVE_HOURS, UsagePayer.PLATFORM, PROVIDER_A,
                                UsageResource.LLM, "IMAGE", null, null, "2", 2),
                        balance(UsageWindowKind.FIVE_HOURS, UsagePayer.PLATFORM, null,
                                UsageResource.TOOL, null, WEB, WEB_SEARCH, "3", 3),
                        balance(UsageWindowKind.WEEK, UsagePayer.PLATFORM, PROVIDER_A,
                                UsageResource.LLM, "CHAT", null, null, "10", 10),
                        balance(UsageWindowKind.WEEK, UsagePayer.PLATFORM, PROVIDER_A,
                                UsageResource.LLM, "IMAGE", null, null, "4", 4),
                        balance(UsageWindowKind.WEEK, UsagePayer.PLATFORM, null,
                                UsageResource.TOOL, null, WEB, WEB_SEARCH, "6", 6)));

        PlanUsage usage = serviceAt(NOW).totals(USER_ID);

        assertPoints("14", usage.points(UsageWindowKind.WEEK,
                key -> key.resource() == UsageResource.LLM));
        assertPoints("6", usage.points(UsageWindowKind.WEEK,
                key -> key.resource() == UsageResource.TOOL));
        assertPoints("2", usage.points(UsageWindowKind.FIVE_HOURS,
                key -> LlmPurpose.IMAGE.name().equals(key.modelPurpose())));
        assertPoints("20", usage.points(UsageWindowKind.WEEK, key -> true));
    }

    @Test
    @DisplayName("снимок несёт состояния окон, по которым посчитаны суммы")
    void snapshotCarriesWindowStates() {
        when(windowService.states(USER_ID, NOW)).thenReturn(bothActive());
        when(balanceRepository.findByUserIdAndPayerOrderByWindow(USER_ID, UsagePayer.PLATFORM))
                .thenReturn(List.of());

        PlanUsage usage = serviceAt(NOW).totals(USER_ID);

        assertEquals(active(FIVE_ANCHOR, UsageWindowKind.FIVE_HOURS),
                usage.state(UsageWindowKind.FIVE_HOURS));
        assertEquals(active(WEEK_ANCHOR, UsageWindowKind.WEEK),
                usage.state(UsageWindowKind.WEEK));
        verify(windowService).states(USER_ID, NOW);
    }
}
