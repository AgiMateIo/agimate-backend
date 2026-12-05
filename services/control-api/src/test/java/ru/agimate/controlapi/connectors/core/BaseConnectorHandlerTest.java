package ru.agimate.controlapi.connectors.core;

import ru.agimate.controlapi.connectors.core.dto.ToolUi;
import ru.agimate.controlapi.connectors.core.dto.ToolAudience;
import ru.agimate.controlapi.connectors.core.annotation.ToolVisibility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.connectors.core.annotation.Job;
import ru.agimate.controlapi.connectors.core.annotation.Tool;
import ru.agimate.controlapi.connectors.core.annotation.ToolAnnotations;
import ru.agimate.controlapi.connectors.core.annotation.ToolDisclosure;
import ru.agimate.controlapi.database.enums.Disclosure;
import ru.agimate.controlapi.connectors.core.annotation.ToolParam;
import ru.agimate.controlapi.connectors.core.dto.ConnectorToolSpec;
import ru.agimate.controlapi.connectors.core.dto.JsonSchema;
import ru.agimate.controlapi.connectors.core.dto.JobSpec;
import ru.agimate.controlapi.database.enums.ConnectorJobType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("BaseConnectorHandler")
class BaseConnectorHandlerTest {

    private static final ConnectorEnv CONTEXT = new ConnectorEnv(
            "connectionId-1", UUID.randomUUID(), UUID.randomUUID(), null, null, null, Map.of("token", "secret"), null, null);

    private TestToolService toolService;
    private TestConnectorService handler;

    @BeforeEach
    void setUp() {
        toolService = new TestToolService();
        handler = new TestConnectorService(toolService);
    }

    @Nested
    @DisplayName("getTools")
    class GetTools {

        @Test
        @DisplayName("возвращает @Tool-методы без @Job")
        void exposesPlainTools() {
            Map<String, ConnectorToolSpec> tools = handler.getTools();

            assertTrue(tools.containsKey("test.echo"));
            assertTrue(tools.containsKey("test.fail"));
            assertEquals("Echo text back", tools.get("test.echo").description());
        }

        @Test
        @DisplayName("исключает @Job-методы")
        void excludesJobMethods() {
            Map<String, ConnectorToolSpec> tools = handler.getTools();

            assertFalse(tools.containsKey("test.periodic_task"));
            assertFalse(tools.containsKey("test.cron_task"));
        }

        @Test
        @DisplayName("исключает @Tool(visibility = {})-метод")
        void excludesInternalTools() {
            Map<String, ConnectorToolSpec> tools = handler.getTools();

            assertFalse(tools.containsKey("test.internal_target"));
        }

        @Test
        @DisplayName("видимость всегда явная в ui: по умолчанию только модель, VIEW — только вью; ссылка на вью — из view")
        void carriesExplicitVisibility() {
            Map<String, ConnectorToolSpec> tools = handler.getTools();

            assertEquals(List.of("model"), tools.get("test.echo").ui().visibility());
            assertEquals(List.of("app"), tools.get("test.view_only").ui().visibility());
            assertFalse(ToolUi.visibleTo(tools.get("test.view_only").ui(), ToolAudience.MODEL));
            assertFalse(ToolUi.visibleTo(tools.get("test.echo").ui(), ToolAudience.VIEW));
            assertEquals("ui://test/panel", tools.get("test.view_only").ui().resourceUri());
            assertNull(tools.get("test.echo").ui().resourceUri());
        }

        @Test
        @DisplayName("@Tool(disclosure) доезжает до спеки; INHERIT — null, решает ось коннектора")
        void disclosureOverride() {
            assertNull(handler.getTools().get("test.echo").disclosure());
            assertEquals(Disclosure.LAZY, handler.getTools().get("test.readonly").disclosure());
        }

        @Test
        @DisplayName("строит inputSchema/outputSchema рефлексией и дефолтные MCP-хинты")
        void buildsMcpSpec() {
            ConnectorToolSpec echo = handler.getTools().get("test.echo");

            assertEquals("Echo text back", echo.description());

            // inputSchema из параметров метода (имена через -parameters, описания из @ToolParam)
            assertEquals("object", echo.inputSchema().type());
            assertEquals("string", echo.inputSchema().properties().get("text").type());
            assertEquals("Text", echo.inputSchema().properties().get("text").description());
            assertTrue(echo.inputSchema().required().contains("text"));
            assertTrue(echo.inputSchema().required().contains("count"));

            // Map<String,Object> → object + additionalProperties = {} (any)
            assertEquals("object", echo.outputSchema().type());
            assertNotNull(echo.outputSchema().additionalProperties());

            // хинты не заданы → пессимистичные дефолты MCP
            assertFalse(echo.annotations().readOnlyHint());
            assertTrue(echo.annotations().destructiveHint());
        }

        @Test
        @DisplayName("read-only тул не отдаётся деструктивным, хотя дефолт хинта пессимистичен")
        void readOnlyToolIsNotAdvertisedDestructive() {
            ConnectorToolSpec readonly = handler.getTools().get("test.readonly");

            assertTrue(readonly.annotations().readOnlyHint());
            assertFalse(readonly.annotations().destructiveHint());
        }

        @Test
        @DisplayName("у тула без параметров inputSchema — пустой object (MCP-требование)")
        void zeroArgToolHasObjectInputSchema() {
            ConnectorToolSpec fail = handler.getTools().get("test.fail");

            assertNotNull(fail.inputSchema());
            assertEquals("object", fail.inputSchema().type());
        }

        @Test
        @DisplayName("inputSchema типизированных параметров: integer и enum")
        void buildsTypedParamSchema() {
            JsonSchema schema = handler.getTools().get("test.typed").inputSchema();

            assertEquals("integer", schema.properties().get("n").type());
            assertEquals("string", schema.properties().get("kind").type());
            assertTrue(schema.properties().get("kind").enumValues().contains("CRON"));
        }
    }

    @Nested
    @DisplayName("getJobs")
    class GetTasks {

        @Test
        @DisplayName("строит PERIODIC-спеку из атрибутов аннотации")
        void buildsPeriodicSpecification() {
            JobSpec spec = handler.getJobs().get("test.periodic_task");

            assertNotNull(spec);
            assertEquals(ConnectorJobType.PERIODIC, spec.type());
            assertEquals(5L, spec.config().get("intervalSeconds"));
            assertEquals(60, spec.timeoutSeconds());
            assertTrue(spec.args().isEmpty());
        }

        @Test
        @DisplayName("строит CRON-спеку из атрибутов аннотации")
        void buildsCronSpecification() {
            JobSpec spec = handler.getJobs().get("test.cron_task");

            assertNotNull(spec);
            assertEquals(ConnectorJobType.CRON, spec.type());
            assertEquals("0 0 * * * *", spec.config().get("cron"));
            assertEquals("Europe/Moscow", spec.config().get("zone"));
            assertEquals(120, spec.timeoutSeconds());
        }

        @Test
        @DisplayName("окно едет в декларации базой, а не уже сдвинутым выражением")
        void keepsTheWindowBesideTheBase() {
            JobSpec spec = handler.getJobs().get("test.spread_task");

            assertNotNull(spec);
            assertEquals("0 0 3 * * *", spec.config().get("cron"));
            assertEquals(3600L, spec.config().get("spreadSeconds"));
            assertFalse(spec.config().containsKey("baseCron"));
        }

        @Test
        @DisplayName("не содержит обычных тулов")
        void excludesPlainTools() {
            assertFalse(handler.getJobs().containsKey("test.echo"));
        }

        @Test
        @DisplayName("не содержит @Tool(visibility = {})-метод (это не декларативная джоба)")
        void excludesInternalTarget() {
            assertFalse(handler.getJobs().containsKey("test.internal_target"));
        }
    }

    @Nested
    @DisplayName("executeTool")
    class ExecuteTool {

        @Test
        @DisplayName("вызывает метод и маппит аргументы по именам параметров")
        void invokesToolWithArgs() {
            Map<String, Object> result = handler.executeTool(CONTEXT, "test.echo",
                    Map.of("text", "hello", "count", 3));

            assertEquals("hello", result.get("text"));
            assertEquals("3", result.get("count")); // число сконвертировано в String-параметр
        }

        @Test
        @DisplayName("отклоняет неизвестную тулу")
        void rejectsUnknownTool() {
            assertThrows(ConnectorException.class,
                    () -> handler.executeTool(CONTEXT, "test.unknown", Map.of()));
        }

        @Test
        @DisplayName("биндит не-String параметры (int, enum) через Jackson")
        void bindsTypedArgs() {
            Map<String, Object> result = handler.executeTool(CONTEXT, "test.typed",
                    Map.of("n", 7, "kind", "CRON"));

            assertEquals(7, result.get("n"));
            assertEquals(ConnectorJobType.CRON, result.get("kind"));
        }

        @Test
        @DisplayName("конвертирует элементы коллекции, а не только её саму: List<record> из List<Map>")
        void bindsCollectionElements() {
            // Сырой класс List<Item> — это List, и пришедший от LLM список мап прошёл бы проверку
            // «уже нужного типа» целиком, оставив элементы мапами (ClassCastException внутри тула).
            Map<String, Object> result = handler.executeTool(CONTEXT, "test.records",
                    Map.of("items", List.of(Map.of("name", "болт", "weight", 3))));

            assertEquals(List.of(new Item("болт", 3)), result.get("items"));
        }

        @Test
        @DisplayName("отклоняет @Job-метод")
        void rejectsJobMethod() {
            assertThrows(ConnectorException.class,
                    () -> handler.executeTool(CONTEXT, "test.periodic_task", Map.of()));
        }

        @Test
        @DisplayName("тул только для вью исполним: отказ модели — дело листинга, а не диспатча")
        void executesViewOnlyTool() {
            assertEquals(Map.of("ok", true), handler.executeTool(CONTEXT, "test.view_only", Map.of()));
        }

        @Test
        @DisplayName("отклоняет @Tool(visibility = {})-метод")
        void rejectsInternalTool() {
            assertThrows(ConnectorException.class,
                    () -> handler.executeTool(CONTEXT, "test.internal_target", Map.of()));
        }

        @Test
        @DisplayName("пробрасывает RuntimeException из метода и чистит контекст")
        void propagatesRuntimeExceptionAndClearsContext() {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> handler.executeTool(CONTEXT, "test.fail", Map.of()));

            assertEquals("boom", e.getMessage());
            assertThrows(ConnectorException.class, ConnectorEnvHolder::current);
        }

        @Test
        @DisplayName("привязывает контекст на время вызова и чистит после")
        void bindsAndClearsContext() {
            handler.executeTool(CONTEXT, "test.echo", Map.of("text", "x"));

            assertEquals(CONTEXT, toolService.observedContext);
            assertThrows(ConnectorException.class, ConnectorEnvHolder::current);
        }

        @Test
        @DisplayName("отсутствующие аргументы передаются как null")
        void missingArgsAreNull() {
            Map<String, Object> result = handler.executeTool(CONTEXT, "test.echo", Map.of("text", "x"));

            assertEquals("x", result.get("text"));
            assertNull(result.get("count"));
        }
    }

    @Nested
    @DisplayName("executeJob")
    class ExecuteTask {

        @Test
        @DisplayName("вызывает @Job-метод, void нормализуется в пустую мапу")
        void invokesTaskOnlyMethod() {
            Map<String, Object> result = handler.executeJob(CONTEXT, "test.periodic_task", Map.of());

            assertTrue(result.isEmpty());
            assertEquals(1, toolService.periodicRuns);
            assertEquals(CONTEXT, toolService.observedContext);
        }

        @Test
        @DisplayName("fallback: таска может вызвать обычную тулу")
        void fallsBackToPlainTool() {
            Map<String, Object> result = handler.executeJob(CONTEXT, "test.echo", Map.of("text", "scheduled"));

            assertEquals("scheduled", result.get("text"));
        }

        @Test
        @DisplayName("диспатчит @Tool(visibility = {})-метод (паттерн time.fire)")
        void invokesInternalTargetAsJob() {
            Map<String, Object> result = handler.executeJob(CONTEXT, "test.internal_target", Map.of());

            assertTrue(result.isEmpty());
            assertEquals(1, toolService.internalRuns);
        }

        @Test
        @DisplayName("отклоняет неизвестную таску")
        void rejectsUnknownTask() {
            assertThrows(ConnectorException.class,
                    () -> handler.executeJob(CONTEXT, "test.unknown", Map.of()));
        }
    }

    @Nested
    @DisplayName("несколько тул-сервисов")
    class MultipleToolServices {

        @Test
        @DisplayName("дубль имени @Tool между сервисами роняет конструктор, называя оба класса")
        void duplicateToolNameAcrossServicesFailsFast() {
            var ex = assertThrows(IllegalStateException.class,
                    () -> new TwoServiceConnector(toolService, new ClashingToolService()));
            assertTrue(ex.getMessage().contains("test.echo"));
            assertTrue(ex.getMessage().contains(TestToolService.class.getSimpleName()));
            assertTrue(ex.getMessage().contains(ClashingToolService.class.getSimpleName()));
        }

        @Test
        @DisplayName("тулы всех сервисов объединяются в один каталог и диспетчеризуются к владельцу")
        void toolsFromAllServicesAreMerged() {
            var two = new TwoServiceConnector(toolService, new SecondToolService());

            Map<String, ConnectorToolSpec> tools = two.getTools();
            assertTrue(tools.containsKey("test.echo"));
            assertTrue(tools.containsKey("test.second"));

            Map<String, Object> result = two.executeTool(CONTEXT, "test.second", Map.of());
            assertEquals("from-second", result.get("value"));
            assertThrows(ConnectorException.class, () -> two.executeTool(CONTEXT, "test.unknown", Map.of()));
        }
    }

    static class TwoServiceConnector extends BaseConnectorHandler implements InternalConnectorHandler {

        TwoServiceConnector(Object... toolServices) {
            super(toolServices);
        }

        @Override
        public String connectorCode() {
            return "test";
        }
    }

    /** Declares a name that collides with {@link TestToolService#echo} — the fail-fast case. */
    static class ClashingToolService {

        @Tool(name = "test.echo", description = "Clashing echo")
        public Map<String, Object> echo() {
            return Map.of();
        }
    }

    /** A service with a name only it declares — the merge case. */
    static class SecondToolService {

        @Tool(name = "test.second", description = "A tool from the second service")
        public Map<String, Object> second() {
            return Map.of("value", "from-second");
        }
    }

    static class TestConnectorService extends BaseConnectorHandler implements InternalConnectorHandler {

        TestConnectorService(TestToolService toolService) {
            super(toolService);
        }

        @Override
        public String connectorCode() {
            return "test";
        }
    }

    static class TestToolService {

        ConnectorEnv observedContext;
        int periodicRuns;
        int internalRuns;

        @Tool(name = "test.echo", description = "Echo text back")
        public Map<String, Object> echo(@ToolParam("Text") String text, @ToolParam("Count") String count) {
            observedContext = ConnectorEnvHolder.current();
            Map<String, Object> result = new HashMap<>();
            result.put("text", text);
            result.put("count", count);
            return result;
        }

        @Tool(name = "test.fail", description = "Always fails")
        public Map<String, Object> fail() {
            throw new IllegalStateException("boom");
        }

        @Tool(name = "test.readonly", description = "Reads and changes nothing",
                annotations = @ToolAnnotations(readOnlyHint = true), disclosure = ToolDisclosure.LAZY)
        public Map<String, Object> readonly() {
            return Map.of();
        }

        @Tool(name = "test.periodic_task", description = "Periodic background task")
        @Job(intervalSeconds = 5, timeoutSeconds = 60)
        public void periodicTask() {
            observedContext = ConnectorEnvHolder.current();
            periodicRuns++;
        }

        @Tool(name = "test.cron_task", description = "Cron background task")
        @Job(type = ConnectorJobType.CRON, cron = "0 0 * * * *", zone = "Europe/Moscow", timeoutSeconds = 120)
        public void cronTask() {
        }

        @Tool(name = "test.spread_task", description = "Cron background task with a window")
        @Job(type = ConnectorJobType.CRON, cron = "0 0 3 * * *", spreadSeconds = 3600, timeoutSeconds = 120)
        public void spreadTask() {
        }

        @Tool(name = "test.internal_target", description = "Hidden dispatch target (job-scheduled, not an LLM tool)",
                visibility = {})
        public void internalTarget() {
            observedContext = ConnectorEnvHolder.current();
            internalRuns++;
        }

        @Tool(name = "test.view_only", description = "Called by a view, never by the model",
                visibility = ToolVisibility.VIEW, view = "ui://test/panel")
        public Map<String, Object> viewOnly() {
            return Map.of("ok", true);
        }

        @Tool(name = "test.typed", description = "Non-String typed params")
        public Map<String, Object> typed(@ToolParam("Number") int n, @ToolParam("Kind") ConnectorJobType kind) {
            Map<String, Object> result = new HashMap<>();
            result.put("n", n);
            result.put("kind", kind);
            return result;
        }

        @Tool(name = "test.records", description = "List of records as a parameter")
        public Map<String, Object> records(@ToolParam("Items") List<Item> items) {
            Map<String, Object> result = new HashMap<>();
            result.put("items", items);
            return result;
        }
    }

    public record Item(String name, int weight) {
    }
}
