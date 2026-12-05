package ru.agimate.controlapi.service.llm.media;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.enums.LlmProviderType;
import ru.agimate.controlapi.database.enums.MediaTransportType;
import ru.agimate.controlapi.service.llm.LlmCredentialsResolver.ResolvedLlm;
import ru.agimate.controlapi.service.llm.media.MediaTransport.GenerationRequest;
import ru.agimate.controlapi.service.llm.media.MediaTransport.InputImage;

import java.math.BigDecimal;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("MediaEndpointTransport — тело запроса и чтение ответа медийного эндпойнта")
class MediaEndpointTransportTest {

    private static final byte[] PNG_BYTES = new byte[]{(byte) 0x89, 'P', 'N', 'G'};

    private static ResolvedLlm resolved(Map<String, Object> extraBody) {
        return resolved(extraBody, Map.of());
    }

    private static ResolvedLlm resolved(Map<String, Object> extraBody, Map<String, Object> metadata) {
        LlmProvider provider = LlmProvider.builder()
                .id(UUID.randomUUID())
                .name("polza")
                .providerType(LlmProviderType.OPENAI_COMPATIBLE)
                .baseUrl("https://api.polza.ai/api/v1")
                .mediaTransport(MediaTransportType.MEDIA_ENDPOINT)
                .build();
        return new ResolvedLlm(provider, "google/gemini-2.5-flash-image", "sk-key", extraBody,
                List.of("image", "text"), List.of("image", "text"), metadata, false);
    }

    /** Форма листинга провайдера: параметры модели лежат в top_provider.parameters. */
    private static Map<String, Object> metadataWith(Map<String, Object> parameters) {
        return Map.of("top_provider", Map.of("parameters", parameters));
    }

    @Nested
    @DisplayName("body")
    class Body {

        @Test
        @DisplayName("генерация: model + async=true (результат забирается опросом) + input.prompt, без images")
        void generation() {
            Map<String, Object> body = MediaEndpointTransport.body(
                    new GenerationRequest(resolved(Map.of()), "нарисуй кота", List.of()));

            assertEquals("google/gemini-2.5-flash-image", body.get("model"));
            assertEquals(true, body.get("async"),
                    "долгая тишина в соединении убивает генерацию: ждём ответ опросом, а не в том же запросе");
            Map<?, ?> input = (Map<?, ?>) body.get("input");
            assertEquals("нарисуй кота", input.get("prompt"));
            assertFalse(input.containsKey("images"), "без исходников ключ images не появляется");
        }

        @Test
        @DisplayName("редактирование: исходники — голый base64, без data-URI-префикса")
        void sourcesAsBareBase64() {
            Map<String, Object> body = MediaEndpointTransport.body(new GenerationRequest(
                    resolved(Map.of()), "сделай фон синим",
                    List.of(new InputImage("image/png", PNG_BYTES))));

            List<?> images = (List<?>) ((Map<?, ?>) body.get("input")).get("images");
            assertEquals(1, images.size());
            Map<?, ?> image = (Map<?, ?>) images.get(0);
            assertEquals("base64", image.get("type"));
            assertEquals(Base64.getEncoder().encodeToString(PNG_BYTES), image.get("data"));
        }

        @Test
        @DisplayName("extra_body ложится под ядро: input.aspect_ratio доезжает, prompt не затирается")
        void extraBodyMergesUnderTheCore() {
            Map<String, Object> body = MediaEndpointTransport.body(new GenerationRequest(
                    resolved(Map.of("input", Map.of("aspect_ratio", "16:9"))),
                    "нарисуй кота", List.of()));

            Map<?, ?> input = (Map<?, ?>) body.get("input");
            assertEquals("16:9", input.get("aspect_ratio"));
            assertEquals("нарисуй кота", input.get("prompt"));
        }

        @Test
        @DisplayName("объявленные моделью параметры доезжают, даже если не помечены required")
        void fillsDeclaredParameters() {
            // Форма google/gemini-3.1-flash-lite-image: required нет ни у чего, но без aspect_ratio 400.
            Map<String, Object> body = MediaEndpointTransport.body(new GenerationRequest(
                    resolved(Map.of(), metadataWith(Map.of(
                            "prompt", Map.of("max_length", 16000),
                            "aspect_ratio", Map.of("values", List.of("1:1", "16:9")),
                            "image_resolution", Map.of("values", List.of("1K")),
                            "quality", Map.of("default", "basic", "values", List.of("basic", "high")),
                            "images", Map.of("min", 0, "max", 10)))),
                    "нарисуй кота", List.of()));

            Map<?, ?> input = (Map<?, ?>) body.get("input");
            assertEquals("1:1", input.get("aspect_ratio"), "нет default → первое допустимое значение");
            assertEquals("1K", input.get("image_resolution"));
            assertEquals("basic", input.get("quality"), "default побеждает первое значение");
            assertEquals("нарисуй кота", input.get("prompt"), "prompt берётся из вызова, не из декларации");
            assertFalse(input.containsKey("images"), "images приходят из вызова, декларация их не создаёт");
        }

        @Test
        @DisplayName("параметр без default и values (seed, upscale_factor) не выдумывается")
        void skipsParametersWithoutDeclaredValues() {
            Map<String, Object> defaults = MediaEndpointTransport.declaredDefaults(
                    resolved(Map.of(), metadataWith(Map.of(
                            "seed", Map.of("min", 0, "max", 999),
                            "aspect_ratio", Map.of("default", "1:1")))));

            assertEquals(Map.of("aspect_ratio", "1:1"), defaults);
        }

        @Test
        @DisplayName("extra_body побеждает объявленное значение — настройка руками сильнее листинга")
        void extraBodyWinsOverDeclaredDefault() {
            Map<String, Object> body = MediaEndpointTransport.body(new GenerationRequest(
                    resolved(Map.of("input", Map.of("aspect_ratio", "21:9")),
                            metadataWith(Map.of("aspect_ratio", Map.of("default", "1:1")))),
                    "нарисуй кота", List.of()));

            assertEquals("21:9", ((Map<?, ?>) body.get("input")).get("aspect_ratio"));
        }

        @Test
        @DisplayName("модели нет в реестре — тело как раньше, без выдуманных параметров")
        void noMetadataNoDefaults() {
            Map<String, Object> body = MediaEndpointTransport.body(
                    new GenerationRequest(resolved(Map.of()), "нарисуй кота", List.of()));

            assertEquals(Map.of("prompt", "нарисуй кота"), body.get("input"));
        }
    }

    @Nested
    @DisplayName("чтение ответа")
    class ResponseReading {

        @Test
        @DisplayName("завершённая генерация: ссылка из data[0].url")
        void resultUrl() {
            assertEquals("https://s3.polza.ai/f/1.png", MediaEndpointTransport.resultUrl(
                    Map.of("status", "completed", "data", List.of(Map.of("url", "https://s3.polza.ai/f/1.png")))));
        }

        @Test
        @DisplayName("статус присылает data объектом, а не массивом — ссылка читается и так")
        void resultUrlFromSingleObject() {
            assertEquals("https://files.example/f/2.png", MediaEndpointTransport.resultUrl(
                    Map.of("status", "completed", "data", Map.of("url", "https://files.example/f/2.png"))));
        }

        @Test
        @DisplayName("completed без ссылки — ошибка, а не пустой результат")
        void completedWithoutLink() {
            assertThrows(MediaInferenceException.class,
                    () -> MediaEndpointTransport.resultUrl(Map.of("status", "completed", "data", List.of())));
        }

        @Test
        @DisplayName("failed — ошибка с текстом провайдера")
        void failedStatus() {
            MediaInferenceException e = assertThrows(MediaInferenceException.class,
                    () -> MediaEndpointTransport.requireNotFailed(
                            Map.of("status", "failed", "error", "content policy")));

            assertTrue(e.getMessage().contains("content policy"), e.getMessage());
        }

        @Test
        @DisplayName("ответ без статуса не принимается за успех")
        void missingStatus() {
            assertThrows(MediaInferenceException.class,
                    () -> MediaEndpointTransport.requireNotFailed(Map.of("data", List.of())));
        }

        @Test
        @DisplayName("id для поллинга: requestId у submit, id у статуса")
        void pollId() {
            assertEquals("gen_1", MediaEndpointTransport.id(Map.of("requestId", "gen_1")));
            assertEquals("gen_2", MediaEndpointTransport.id(Map.of("id", "gen_2")));
            assertThrows(MediaInferenceException.class,
                    () -> MediaEndpointTransport.id(Map.of("status", "pending")));
        }
    }

    @Nested
    @DisplayName("стоимость")
    class Cost {

        @Test
        @DisplayName("число и строка читаются одинаково")
        void numberAndString() {
            assertEquals(0, new BigDecimal("3.5").compareTo(
                    MediaEndpointTransport.costRub(Map.of("usage", Map.of("cost_rub", 3.5)))));
            assertEquals(0, new BigDecimal("3.5").compareTo(
                    MediaEndpointTransport.costRub(Map.of("usage", Map.of("cost_rub", "3.500000")))));
        }

        @Test
        @DisplayName("нет суммы или она нечитаема — null, а не выдуманная цена")
        void missingOrInvalid() {
            assertNull(MediaEndpointTransport.costRub(Map.of("status", "completed")));
            assertNull(MediaEndpointTransport.costRub(Map.of("usage", Map.of())));
            assertNull(MediaEndpointTransport.costRub(Map.of("usage", Map.of("cost_rub", "not a price"))));
            assertNull(MediaEndpointTransport.costRub(Map.of("usage", Map.of("cost_rub", true))));
        }

        @Test
        @DisplayName("нулевая, отрицательная или запредельная сумма отбрасывается с предупреждением")
        void unusableReportedCostIsDropped() {
            assertNull(MediaEndpointTransport.costRub(Map.of("usage", Map.of("cost_rub", 0))));
            assertNull(MediaEndpointTransport.costRub(Map.of("usage", Map.of("cost_rub", -5))));
            assertNull(MediaEndpointTransport.costRub(
                    Map.of("usage", Map.of("cost_rub", new BigDecimal("1000001")))));
        }

        @Test
        @DisplayName("огромный показатель степени: отвергается без исключения и без гигантской строки")
        void hugeExponentIsRejected() {
            // 1E+999999999 would be a gigabyte as a plain string; the warning logs it in scientific form.
            assertNull(MediaEndpointTransport.costRub(Map.of("usage", Map.of("cost_rub", "1e999999999"))));
            // A negative exponent keeps the value tiny and positive, but its scale is ~10^9 — not money.
            assertNull(MediaEndpointTransport.costRub(Map.of("usage", Map.of("cost_rub", "1e-999999999"))));
        }

        @Test
        @DisplayName("литерал длиннее 64 символов: отвергнут, в лог — длина и короткое превью")
        void overlongLiteralLogsBoundedWarning() {
            Logger logger = (Logger) LoggerFactory.getLogger(MediaEndpointTransport.class);
            logger.setAdditive(false);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            String literal = "1e\n" + "9".repeat(99);
            try {
                assertNull(MediaEndpointTransport.costRub(
                        Map.of("usage", Map.of("cost_rub", literal))));

                assertEquals(1, appender.list.size());
                String message = appender.list.get(0).getFormattedMessage();
                assertTrue(message.contains("length=102"), message);
                assertTrue(message.contains("preview='"), message);
                assertFalse(message.contains(literal), "сырой литерал в лог не попадает");
                assertFalse(message.contains("\n"), "управляющие символы из превью вырезаны");
                assertTrue(message.length() < 200, "предупреждение ограничено: " + message.length());
            } finally {
                logger.detachAppender(appender);
                logger.setAdditive(true);
            }
        }

        @Test
        @DisplayName("обычные цены с дробной частью до 12 знаков проходят")
        void normalCostsParse() {
            assertEquals(0, new BigDecimal("0.0051234").compareTo(MediaEndpointTransport.costRub(
                    Map.of("usage", Map.of("cost_rub", "0.0051234")))));
            assertEquals(0, new BigDecimal("0.0000030").compareTo(MediaEndpointTransport.costRub(
                    Map.of("usage", Map.of("cost_rub", "3.0E-6")))));
        }
    }
}
