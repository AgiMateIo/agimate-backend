package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.UsagePlan;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageResource;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.dto.MessageError;
import ru.agimate.controlapi.service.dto.MessageErrorCodes;
import ru.agimate.controlapi.service.llm.QuotaExceededException;
import ru.agimate.controlapi.service.usage.UsageWindowService.WindowState;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.PlanUsage;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.Row;
import ru.agimate.controlapi.service.usage.plan.PlanTotalsService.WindowSum;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanDefinition;
import ru.agimate.controlapi.service.usage.plan.UsagePlanService.PlanLimits;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PlanQuotaEnforcer: общий лимит первым, затем потолки вызова")
class PlanQuotaEnforcerTest {

    private static final ZoneOffset UTC = ZoneOffset.UTC;
    private static final UUID USER_ID = UUID.randomUUID();
    private static final String WEB = "web";
    private static final String WEB_SEARCH = "web_search";

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);
    private static final LocalDateTime FIVE_RESET = NOW.plusHours(2);
    private static final LocalDateTime WEEK_RESET = NOW.plusDays(3);
    private static final String FIVE_RESET_TEXT = "Обновится в 14:00 UTC.";
    private static final String WEEK_RESET_TEXT = "Обновится 11 декабря, 12:00 UTC.";

    @Mock
    private UsagePlanService usagePlanService;
    @Mock
    private PlanTotalsService planTotalsService;
    private PlanQuotaEnforcer enforcer;

    @BeforeEach
    void setUp() {
        enforcer = new PlanQuotaEnforcer(usagePlanService, planTotalsService,
                Clock.fixed(NOW.toInstant(UTC), UTC));
    }

    private static UsagePlan plan(String code, String name) {
        return UsagePlan.builder().code(code).name(name).build();
    }

    private static UsagePlanLimit cap(UsageResource resource, String modelPurpose,
                                      String connectorCode, String toolName,
                                      UsageWindowKind window, String limitPoints) {
        return UsagePlanLimit.builder()
                .window(window)
                .limitPoints(new BigDecimal(limitPoints))
                .resource(resource)
                .modelPurpose(modelPurpose)
                .connectorCode(connectorCode)
                .toolName(toolName)
                .build();
    }

    private static Row row(SliceKey key, String points5h, String pointsWeek) {
        return new Row(key, new BigDecimal(points5h), 1, new BigDecimal(pointsWeek), 1);
    }

    private static PlanDefinition definition(UsagePlan plan, boolean assigned, String fiveHours,
                                             String week, UsagePlanLimit... caps) {
        return new PlanDefinition(plan, assigned,
                new PlanLimits(new BigDecimal(fiveHours), new BigDecimal(week)), List.of(caps));
    }

    private static Map<UsageWindowKind, WindowState> activeStates() {
        return Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowState(NOW.minusHours(3), FIVE_RESET, true),
                UsageWindowKind.WEEK, new WindowState(NOW.minusDays(4), WEEK_RESET, true));
    }

    private static Map<UsageWindowKind, WindowState> inactiveFiveHours() {
        return Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowState(null, null, false),
                UsageWindowKind.WEEK, new WindowState(NOW.minusDays(4), WEEK_RESET, true));
    }

    private static Map<UsageWindowKind, WindowState> inactiveWeek() {
        return Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowState(NOW.minusHours(3), FIVE_RESET, true),
                UsageWindowKind.WEEK, new WindowState(null, null, false));
    }

    private static PlanUsage totals(String fiveHours, String week, Row... rows) {
        return totals(activeStates(), fiveHours, week, rows);
    }

    private static PlanUsage totals(Map<UsageWindowKind, WindowState> states,
                                    String fiveHours, String week, Row... rows) {
        return new PlanUsage(states, Map.of(
                UsageWindowKind.FIVE_HOURS, new WindowSum(new BigDecimal(fiveHours), 1),
                UsageWindowKind.WEEK, new WindowSum(new BigDecimal(week), 1)), List.of(rows));
    }

    private void given(PlanDefinition definition, PlanUsage totals) {
        when(usagePlanService.definition(USER_ID)).thenReturn(definition);
        when(planTotalsService.totals(USER_ID)).thenReturn(totals);
    }

    @Nested
    @DisplayName("общий лимит")
    class General {

        @Test
        @DisplayName("отказ называет момент сброса")
        void refusesWithResetMoment() {
            given(definition(plan("free", "Free"), true, "100", "1000"), totals("100", "50"));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));

            assertEquals("Пятичасовой лимит плана «Free» исчерпан. " + FIVE_RESET_TEXT,
                    e.getMessage());
            assertEquals(UsageWindowKind.FIVE_HOURS, e.getWindow());
        }

        @Test
        @DisplayName("отказ несёт plan.quota_exceeded: окно, область PLAN и момент сброса")
        void generalRefusalCarriesError() {
            given(definition(plan("free", "Free"), true, "100", "1000"), totals("100", "50"));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));

            assertEquals(new MessageError(MessageErrorCodes.PLAN_QUOTA_EXCEEDED, Map.of(
                    "window", "FIVE_HOURS", "scope", "PLAN",
                    "resetsAt", "2026-12-08T14:00:00Z")), e.getError());
        }

        @Test
        @DisplayName("исчерпаны оба окна — отказ называет недельное и его момент сброса")
        void bothWindowsRefusedNamesWeek() {
            given(definition(plan("free", "Free"), true, "100", "1000"), totals("100", "1000"));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));

            assertTrue(e.getMessage().contains("Недельный"), e.getMessage());
            assertTrue(e.getMessage().contains(WEEK_RESET_TEXT), e.getMessage());
            assertEquals(UsageWindowKind.WEEK, e.getWindow());
            assertEquals(new MessageError(MessageErrorCodes.PLAN_QUOTA_EXCEEDED, Map.of(
                    "window", "WEEK", "scope", "PLAN",
                    "resetsAt", "2026-12-11T12:00:00Z")), e.getError());
        }

        @Test
        @DisplayName("used == limit — отказ, граница включительная")
        void limitIsInclusive() {
            given(definition(plan("free", "Free"), true, "100", "1000"), totals("100", "999.999999"));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));

            assertEquals(UsageWindowKind.FIVE_HOURS, e.getWindow());
        }

        @Test
        @DisplayName("исчерпан и общий лимит, и потолок — отказ про общий лимит")
        void generalLimitWinsOverCap() {
            given(definition(plan("free", "Free"), true, "100", "1000",
                            cap(UsageResource.TOOL, null, WEB, WEB_SEARCH,
                                    UsageWindowKind.FIVE_HOURS, "10")),
                    totals("100", "50", row(SliceKey.tool(WEB, WEB_SEARCH), "10", "10")));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkTool(USER_ID, WEB, WEB_SEARCH));

            assertTrue(e.getMessage().contains("лимит плана «Free» исчерпан"), e.getMessage());
            assertFalse(e.getMessage().contains("на инструмент"), e.getMessage());
            assertTrue(e.getMessage().contains(FIVE_RESET_TEXT), e.getMessage());
        }

        @Test
        @DisplayName("неактивное пятичасовое окно в снимке — отказа нет")
        void expiredWindowDoesNotRefuse() {
            given(definition(plan("free", "Free"), true, "100", "1000"),
                    totals(inactiveFiveHours(), "100", "50"));

            assertDoesNotThrow(() -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));
        }

        @Test
        @DisplayName("общий лимит истёк, но окно неактивно — потолок всё равно проверяется")
        void inactiveGeneralWindowFallsThroughToCaps() {
            given(definition(plan("pro", "Pro"), true, "100", "1000",
                            cap(UsageResource.TOOL, null, WEB, WEB_SEARCH, UsageWindowKind.WEEK, "20")),
                    totals(inactiveFiveHours(), "100", "20",
                            row(SliceKey.tool(WEB, WEB_SEARCH), "10", "20")));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkTool(USER_ID, WEB, WEB_SEARCH));

            assertEquals(UsageWindowKind.WEEK, e.getWindow(),
                    "неактивный общий лимит не скрывает исчерпанный недельный потолок");
            assertTrue(e.getMessage().contains("на инструмент"), e.getMessage());
        }

        @Test
        @DisplayName("план не назначен — отказ называет план из определения")
        void freePlanAppliesWithoutAssignment() {
            given(definition(plan("free", "Free fallback"), false, "100", "1000"), totals("100", "0"));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));

            assertEquals("Пятичасовой лимит плана «Free fallback» исчерпан. " + FIVE_RESET_TEXT,
                    e.getMessage());
        }
    }

    @Nested
    @DisplayName("потолки")
    class Caps {

        @Test
        @DisplayName("потолок инструмента исчерпан, план нет — отказ, getWindow() == окну потолка")
        void toolCapRefused() {
            given(definition(plan("pro", "Pro"), true, "1000", "5000",
                            cap(UsageResource.TOOL, null, WEB, WEB_SEARCH, UsageWindowKind.WEEK, "20")),
                    totals("10", "20", row(SliceKey.tool(WEB, WEB_SEARCH), "10", "20")));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkTool(USER_ID, WEB, WEB_SEARCH));

            assertEquals("Недельный лимит плана «Pro» на инструмент «web.web_search» исчерпан."
                    + " Остальная часть плана доступна. " + WEEK_RESET_TEXT, e.getMessage());
            assertEquals(UsageWindowKind.WEEK, e.getWindow());
            assertEquals(new MessageError(MessageErrorCodes.PLAN_QUOTA_EXCEEDED, Map.of(
                    "window", "WEEK", "scope", "CAP", "resetsAt", "2026-12-11T12:00:00Z",
                    "resource", "TOOL", "connectorCode", WEB, "toolName", WEB_SEARCH)),
                    e.getError());
        }

        @Test
        @DisplayName("потолок группы TOOL исчерпан — отказ на любой инструмент")
        void toolGroupCapRefusesAnyTool() {
            given(definition(plan("pro", "Pro"), true, "1000", "5000",
                            cap(UsageResource.TOOL, null, null, null, UsageWindowKind.WEEK, "30")),
                    totals("5", "30", row(SliceKey.tool(WEB, WEB_SEARCH), "5", "30")));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkTool(USER_ID, "telegram", "send"));

            assertEquals("Недельный лимит плана «Pro» на инструменты исчерпан."
                    + " Остальная часть плана доступна. " + WEEK_RESET_TEXT, e.getMessage());
            assertEquals(UsageWindowKind.WEEK, e.getWindow());
            MessageError error = e.getError();
            assertEquals(MessageErrorCodes.PLAN_QUOTA_EXCEEDED, error.code());
            assertEquals("TOOL", error.params().get("resource"));
            assertFalse(error.params().containsKey("connectorCode"));
            assertFalse(error.params().containsKey("toolName"));
        }

        @Test
        @DisplayName("потолок инструмента не трогает другой инструмент")
        void toolCapDoesNotCoverOtherTool() {
            given(definition(plan("pro", "Pro"), true, "1000", "5000",
                            cap(UsageResource.TOOL, null, WEB, WEB_SEARCH, UsageWindowKind.WEEK, "10")),
                    totals("10", "10", row(SliceKey.tool(WEB, WEB_SEARCH), "10", "10")));

            assertDoesNotThrow(() -> enforcer.checkTool(USER_ID, "telegram", "send"));
        }

        @Test
        @DisplayName("собственный потолок проверяется раньше группового")
        void narrowCapWinsOverGroupCap() {
            given(definition(plan("pro", "Pro"), true, "1000", "5000",
                            cap(UsageResource.LLM, LlmPurpose.CHAT.name(), null, null,
                                    UsageWindowKind.WEEK, "10"),
                            cap(UsageResource.LLM, null, null, null,
                                    UsageWindowKind.FIVE_HOURS, "5")),
                    totals("5", "10", row(SliceKey.llm(LlmPurpose.CHAT), "5", "10")));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));

            assertEquals(UsageWindowKind.WEEK, e.getWindow());
            assertEquals("Недельный лимит плана «Pro» на модели для чата исчерпан."
                    + " Остальная часть плана доступна. " + WEEK_RESET_TEXT, e.getMessage());
        }

        @Test
        @DisplayName("исчерпаны оба окна потолка одного разреза — отказ называет недельное")
        void bothCapWindowsRefusedNamesWeek() {
            given(definition(plan("pro", "Pro"), true, "1000", "5000",
                            cap(UsageResource.LLM, LlmPurpose.CHAT.name(), null, null,
                                    UsageWindowKind.FIVE_HOURS, "5"),
                            cap(UsageResource.LLM, LlmPurpose.CHAT.name(), null, null,
                                    UsageWindowKind.WEEK, "10")),
                    totals("5", "10", row(SliceKey.llm(LlmPurpose.CHAT), "5", "10")));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));

            assertEquals(UsageWindowKind.WEEK, e.getWindow());
            assertTrue(e.getMessage().contains("Недельный"), e.getMessage());
        }

        @Test
        @DisplayName("неактивное недельное окно в снимке — отказа нет")
        void expiredCapWindowDoesNotRefuse() {
            given(definition(plan("pro", "Pro"), true, "1000", "5000",
                            cap(UsageResource.TOOL, null, WEB, WEB_SEARCH, UsageWindowKind.WEEK, "20")),
                    totals(inactiveWeek(), "10", "20",
                            row(SliceKey.tool(WEB, WEB_SEARCH), "10", "20")));

            assertDoesNotThrow(() -> enforcer.checkTool(USER_ID, WEB, WEB_SEARCH));
        }

        @Test
        @DisplayName("потолок назначения исчерпан — отказ называет назначение")
        void purposeCapRefused() {
            given(definition(plan("pro", "Pro"), true, "1000", "5000",
                            cap(UsageResource.LLM, LlmPurpose.IMAGE.name(), null, null,
                                    UsageWindowKind.WEEK, "15")),
                    totals("10", "15", row(SliceKey.llm(LlmPurpose.IMAGE), "10", "15")));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.IMAGE));

            assertEquals("Недельный лимит плана «Pro» на модели для изображений исчерпан."
                    + " Остальная часть плана доступна. " + WEEK_RESET_TEXT, e.getMessage());
            assertEquals(UsageWindowKind.WEEK, e.getWindow());
            MessageError error = e.getError();
            assertEquals("LLM", error.params().get("resource"));
            assertEquals("IMAGE", error.params().get("purpose"));
            assertFalse(error.params().containsKey("connectorCode"));
        }

        @Test
        @DisplayName("потолок группы LLM исчерпан — отказ про модели")
        void llmGroupCapRefused() {
            given(definition(plan("pro", "Pro"), true, "1000", "5000",
                            cap(UsageResource.LLM, null, null, null, UsageWindowKind.FIVE_HOURS, "15")),
                    totals("15", "15", row(SliceKey.llm(LlmPurpose.CHAT), "15", "15")));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));

            assertTrue(e.getMessage().contains("на модели"), e.getMessage());
            assertTrue(e.getMessage().contains(FIVE_RESET_TEXT), e.getMessage());
            assertEquals(UsageWindowKind.FIVE_HOURS, e.getWindow());
            MessageError error = e.getError();
            assertEquals("LLM", error.params().get("resource"));
            assertFalse(error.params().containsKey("purpose"));
        }

        @Test
        @DisplayName("потолок, добавленный в середине окна, видит прежние траты")
        void capAddedMidWindowSeesEarlierSpend() {
            given(definition(plan("pro", "Pro"), true, "1000", "5000",
                            cap(UsageResource.LLM, LlmPurpose.CHAT.name(), null, null,
                                    UsageWindowKind.WEEK, "15")),
                    totals("10", "15", row(SliceKey.llm(LlmPurpose.CHAT), "10", "15")));

            QuotaExceededException e = assertThrows(QuotaExceededException.class,
                    () -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));

            assertTrue(e.getMessage().contains("на модели для чата"), e.getMessage());
            assertTrue(e.getMessage().contains(WEEK_RESET_TEXT), e.getMessage());
        }

        @Test
        @DisplayName("LLM без потолка — проверяется только общий лимит")
        void llmWithoutCapChecksGeneralOnly() {
            given(definition(plan("free", "Free"), true, "100", "1000"),
                    totals("50", "500", row(SliceKey.llm(LlmPurpose.CHAT), "50", "500")));

            assertDoesNotThrow(() -> enforcer.checkLlm(USER_ID, LlmPurpose.CHAT));
        }
    }
}
