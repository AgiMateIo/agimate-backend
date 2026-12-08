package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.projections.PlanUsageRowProjection;
import ru.agimate.controlapi.database.repositories.UsageCounterRepository;
import ru.agimate.controlapi.database.repositories.UsageLogRepository;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.PlanUsage;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.Row;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.WindowSum;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PlanTotalsService: оба окна плана из целых бакетов и хвостов журнала")
class PlanTotalsServiceTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final UUID USER_ID = UUID.randomUUID();
    private static final String WEB = "web";
    private static final String WEB_SEARCH = "web_search";

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 10, 30);
    private static final LocalDateTime FIVE_START = LocalDateTime.of(2026, 12, 5, 5, 30);
    private static final LocalDateTime FIVE_FIRST_FULL = LocalDateTime.of(2026, 12, 5, 6, 0);
    private static final LocalDateTime CURRENT_BUCKET = LocalDateTime.of(2026, 12, 5, 9, 0);
    private static final LocalDateTime WEEK_START = LocalDateTime.of(2026, 11, 28, 10, 30);
    private static final LocalDateTime WEEK_FIRST_FULL = LocalDateTime.of(2026, 11, 28, 12, 0);

    @Mock
    private UsageCounterRepository counterRepository;
    @Mock
    private UsageLogRepository logRepository;

    private PlanTotalsService serviceAt(LocalDateTime now) {
        return new PlanTotalsService(counterRepository, logRepository,
                Clock.fixed(now.toInstant(UTC), UTC));
    }

    private static PlanUsageRowProjection row(String resource, String modelPurpose,
                                              String connectorCode, String toolName,
                                              String points5h, long calls5h,
                                              String pointsWeek, long callsWeek) {
        BigDecimal fiveHourPoints = new BigDecimal(points5h);
        BigDecimal weekPoints = new BigDecimal(pointsWeek);
        return new PlanUsageRowProjection() {
            @Override
            public String getResource() {
                return resource;
            }

            @Override
            public String getModelPurpose() {
                return modelPurpose;
            }

            @Override
            public String getConnectorCode() {
                return connectorCode;
            }

            @Override
            public String getToolName() {
                return toolName;
            }

            @Override
            public BigDecimal getPoints5h() {
                return fiveHourPoints;
            }

            @Override
            public Long getCalls5h() {
                return calls5h;
            }

            @Override
            public BigDecimal getPointsWeek() {
                return weekPoints;
            }

            @Override
            public Long getCallsWeek() {
                return callsWeek;
            }
        };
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
    @DisplayName("слияние выборок")
    class Merge {

        @Test
        @DisplayName("строки бакетов и хвоста складываются по разрезу")
        void bucketAndTailRowsAreAdded() {
            when(counterRepository.planRows(USER_ID, WEEK_FIRST_FULL, CURRENT_BUCKET, FIVE_FIRST_FULL))
                    .thenReturn(List.of(
                            row("LLM", "CHAT", null, null, "2", 3, "10", 12),
                            row("TOOL", null, WEB, WEB_SEARCH, "5", 2, "7", 4)));
            when(logRepository.planTail(USER_ID, FIVE_START, FIVE_FIRST_FULL, WEEK_START,
                    WEEK_FIRST_FULL)).thenReturn(List.of(
                    row("LLM", "CHAT", null, null, "1", 1, "5", 2),
                    row("TOOL", null, WEB, WEB_SEARCH, "0.5", 1, "1.5", 1)));

            PlanUsage usage = serviceAt(NOW).totals(USER_ID);

            assertEquals(2, usage.rows().size(), "один и тот же разрез — одна строка");

            Row llm = rowOf(usage, SliceKey.llm(LlmPurpose.CHAT));
            assertPoints("3", llm.points(UsageWindowKind.FIVE_HOURS));
            assertEquals(4, llm.calls(UsageWindowKind.FIVE_HOURS));
            assertPoints("15", llm.points(UsageWindowKind.WEEK));
            assertEquals(14, llm.calls(UsageWindowKind.WEEK));

            Row tool = rowOf(usage, SliceKey.tool(WEB, WEB_SEARCH));
            assertPoints("5.5", tool.points(UsageWindowKind.FIVE_HOURS));
            assertEquals(3, tool.calls(UsageWindowKind.FIVE_HOURS));
            assertPoints("8.5", tool.points(UsageWindowKind.WEEK));
            assertEquals(5, tool.calls(UsageWindowKind.WEEK));

            assertWindow(usage, UsageWindowKind.FIVE_HOURS, "8.5", 7);
            assertWindow(usage, UsageWindowKind.WEEK, "23.5", 19);
        }

        @Test
        @DisplayName("нет строк — нули по обоим окнам и пустой список разрезов")
        void noRowsIsZero() {
            when(counterRepository.planRows(USER_ID, WEEK_FIRST_FULL, CURRENT_BUCKET, FIVE_FIRST_FULL))
                    .thenReturn(List.of());
            when(logRepository.planTail(USER_ID, FIVE_START, FIVE_FIRST_FULL, WEEK_START,
                    WEEK_FIRST_FULL)).thenReturn(List.of());

            PlanUsage usage = serviceAt(NOW).totals(USER_ID);

            assertTrue(usage.rows().isEmpty());
            assertWindow(usage, UsageWindowKind.FIVE_HOURS, "0", 0);
            assertWindow(usage, UsageWindowKind.WEEK, "0", 0);
            assertPoints("0", usage.points(UsageWindowKind.WEEK, key -> true));
        }
    }

    @Nested
    @DisplayName("выровненное пятичасовое окно")
    class AlignedFiveHours {

        @Test
        @DisplayName("хвост журнала всё равно читается: недельный хвост существует всегда")
        void weekTailIsStillRead() {
            LocalDateTime now = LocalDateTime.of(2026, 12, 5, 11, 0);
            LocalDateTime alignedStart = LocalDateTime.of(2026, 12, 5, 6, 0);
            LocalDateTime currentBucket = LocalDateTime.of(2026, 12, 5, 9, 0);
            LocalDateTime weekStart = LocalDateTime.of(2026, 11, 28, 11, 0);
            LocalDateTime weekFirstFull = LocalDateTime.of(2026, 11, 28, 12, 0);
            when(counterRepository.planRows(USER_ID, weekFirstFull, currentBucket, alignedStart))
                    .thenReturn(List.of(
                            row("LLM", "CHAT", null, null, "2", 2, "10", 10)));
            when(logRepository.planTail(USER_ID, alignedStart, alignedStart, weekStart, weekFirstFull))
                    .thenReturn(List.of(
                            row("LLM", "CHAT", null, null, "0", 0, "4", 3)));

            PlanUsage usage = serviceAt(now).totals(USER_ID);

            assertWindow(usage, UsageWindowKind.FIVE_HOURS, "2", 2);
            assertWindow(usage, UsageWindowKind.WEEK, "14", 13);
            verify(logRepository).planTail(USER_ID, alignedStart, alignedStart, weekStart,
                    weekFirstFull);
        }
    }

    @Test
    @DisplayName("границы окон передаются в запросы")
    void windowBoundsArePassed() {
        when(counterRepository.planRows(USER_ID, WEEK_FIRST_FULL, CURRENT_BUCKET, FIVE_FIRST_FULL))
                .thenReturn(List.of());
        when(logRepository.planTail(USER_ID, FIVE_START, FIVE_FIRST_FULL, WEEK_START,
                WEEK_FIRST_FULL)).thenReturn(List.of());

        serviceAt(NOW).totals(USER_ID);

        ArgumentCaptor<LocalDateTime> fromWeek = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> currentBucket = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> firstFull5h = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(counterRepository).planRows(eq(USER_ID), fromWeek.capture(), currentBucket.capture(),
                firstFull5h.capture());
        assertEquals(WEEK_FIRST_FULL, fromWeek.getValue(), "fromWeek — первый целый бакет недели");
        assertEquals(CURRENT_BUCKET, currentBucket.getValue(), "currentBucket — бакет «сейчас»");
        assertEquals(FIVE_FIRST_FULL, firstFull5h.getValue());

        ArgumentCaptor<LocalDateTime> start5h = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> tailFirstFull5h = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> startWeek = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> firstFullWeek = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(logRepository).planTail(eq(USER_ID), start5h.capture(), tailFirstFull5h.capture(),
                startWeek.capture(), firstFullWeek.capture());
        assertEquals(FIVE_START, start5h.getValue());
        assertEquals(FIVE_FIRST_FULL, tailFirstFull5h.getValue());
        assertEquals(WEEK_START, startWeek.getValue());
        assertEquals(WEEK_FIRST_FULL, firstFullWeek.getValue());
    }

    @Test
    @DisplayName("points(window, predicate) суммирует только подходящие разрезы")
    void pointsFiltersBySlice() {
        when(counterRepository.planRows(USER_ID, WEEK_FIRST_FULL, CURRENT_BUCKET, FIVE_FIRST_FULL))
                .thenReturn(List.of(
                        row("LLM", "CHAT", null, null, "1", 1, "10", 10),
                        row("LLM", "IMAGE", null, null, "2", 2, "4", 4),
                        row("TOOL", null, WEB, WEB_SEARCH, "3", 3, "6", 6)));
        when(logRepository.planTail(USER_ID, FIVE_START, FIVE_FIRST_FULL, WEEK_START,
                WEEK_FIRST_FULL)).thenReturn(List.of());

        PlanUsage usage = serviceAt(NOW).totals(USER_ID);

        assertPoints("14", usage.points(UsageWindowKind.WEEK,
                key -> key.resource() == UsageResource.LLM));
        assertPoints("6", usage.points(UsageWindowKind.WEEK,
                key -> key.resource() == UsageResource.TOOL));
        assertPoints("2", usage.points(UsageWindowKind.FIVE_HOURS,
                key -> LlmPurpose.IMAGE.name().equals(key.modelPurpose())));
        assertPoints("20", usage.points(UsageWindowKind.WEEK, key -> true));
    }
}
