package ru.agimate.controlapi.service.usage.plan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("PlanCaps: какой потолок покрывает какой разрез")
class PlanCapsTest {

    private static final String WEB = "web";
    private static final String WEB_SEARCH = "web_search";

    private static UsagePlanLimit cap(UsageResource resource, String modelPurpose,
                                      String connectorCode, String toolName) {
        return UsagePlanLimit.builder()
                .window(UsageWindowKind.FIVE_HOURS)
                .limitPoints(BigDecimal.ONE)
                .resource(resource)
                .modelPurpose(modelPurpose)
                .connectorCode(connectorCode)
                .toolName(toolName)
                .build();
    }

    @Nested
    @DisplayName("потолок разреза")
    class SliceCap {

        @Test
        @DisplayName("потолок назначения покрывает только своё назначение")
        void purposeCapCoversItsPurposeOnly() {
            UsagePlanLimit cap = cap(UsageResource.LLM, LlmPurpose.CHAT.name(), null, null);

            assertTrue(PlanCaps.covers(cap, SliceKey.llm(LlmPurpose.CHAT)));
            assertFalse(PlanCaps.covers(cap, SliceKey.llm(LlmPurpose.IMAGE)),
                    "другое назначение — не его разрез");
            assertFalse(PlanCaps.covers(cap, SliceKey.llm(LlmPurpose.ROUTINE)));
            assertFalse(PlanCaps.covers(cap, SliceKey.tool(WEB, WEB_SEARCH)),
                    "инструмент не покрывается потолком назначения");
        }

        @Test
        @DisplayName("потолок инструмента покрывает только свой connector.tool")
        void toolCapCoversItsToolOnly() {
            UsagePlanLimit cap = cap(UsageResource.TOOL, null, WEB, WEB_SEARCH);

            assertTrue(PlanCaps.covers(cap, SliceKey.tool(WEB, WEB_SEARCH)));
            assertFalse(PlanCaps.covers(cap, SliceKey.tool(WEB, "web_fetch")),
                    "тот же коннектор, другой инструмент");
            assertFalse(PlanCaps.covers(cap, SliceKey.tool("telegram", WEB_SEARCH)),
                    "то же имя, другой коннектор");
            assertFalse(PlanCaps.covers(cap, SliceKey.llm(LlmPurpose.CHAT)));
        }
    }

    @Nested
    @DisplayName("групповой потолок")
    class GroupCap {

        @Test
        @DisplayName("потолок всех LLM покрывает любое назначение и строку без назначения, но не инструмент")
        void llmGroupCoversEveryLlmRow() {
            UsagePlanLimit cap = cap(UsageResource.LLM, null, null, null);

            assertTrue(PlanCaps.covers(cap, SliceKey.llm(LlmPurpose.CHAT)));
            assertTrue(PlanCaps.covers(cap, SliceKey.llm(LlmPurpose.ROUTINE)));
            assertTrue(PlanCaps.covers(cap, new SliceKey(UsageResource.LLM, null, null, null)),
                    "историческая строка без назначения — тоже LLM");
            assertFalse(PlanCaps.covers(cap, SliceKey.tool(WEB, WEB_SEARCH)));
        }

        @Test
        @DisplayName("потолок всех TOOL покрывает любой инструмент и ни одного LLM")
        void toolGroupCoversEveryToolRow() {
            UsagePlanLimit cap = cap(UsageResource.TOOL, null, null, null);

            assertTrue(PlanCaps.covers(cap, SliceKey.tool(WEB, WEB_SEARCH)));
            assertTrue(PlanCaps.covers(cap, SliceKey.tool("telegram", "send")));
            assertTrue(PlanCaps.covers(cap, new SliceKey(UsageResource.TOOL, null, null, null)),
                    "строка без имени инструмента — тоже TOOL");
            assertFalse(PlanCaps.covers(cap, SliceKey.llm(LlmPurpose.CHAT)));
        }

        @Test
        @DisplayName("isGroup — истина только у потолка без назначения и без имени инструмента")
        void isGroupOnlyForWholeResource() {
            assertTrue(PlanCaps.isGroup(cap(UsageResource.LLM, null, null, null)));
            assertTrue(PlanCaps.isGroup(cap(UsageResource.TOOL, null, null, null)));

            assertFalse(PlanCaps.isGroup(cap(UsageResource.LLM, LlmPurpose.CHAT.name(), null, null)));
            assertFalse(PlanCaps.isGroup(cap(UsageResource.TOOL, null, WEB, WEB_SEARCH)));
        }
    }

    @Test
    @DisplayName("потолок без ресурса — не потолок: ничего не покрывает и не групповой")
    void planWideRowIsNotACap() {
        UsagePlanLimit planWide = cap(null, null, null, null);

        assertFalse(PlanCaps.covers(planWide, SliceKey.llm(LlmPurpose.CHAT)));
        assertFalse(PlanCaps.covers(planWide, SliceKey.tool(WEB, WEB_SEARCH)));
        assertFalse(PlanCaps.isGroup(planWide));
    }
}
