package ru.agimate.controlapi.service.llm.media;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.database.entities.LlmProvider;
import ru.agimate.controlapi.database.entities.StoredFile;
import ru.agimate.controlapi.database.enums.LlmProviderType;
import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.MediaTransportType;
import ru.agimate.controlapi.service.llm.ChatCompletionsHttp;
import ru.agimate.controlapi.service.llm.LlmCredentialsResolver;
import ru.agimate.controlapi.service.llm.LlmCredentialsResolver.ResolvedLlm;
import ru.agimate.controlapi.service.llm.NoCapableModelException;
import ru.agimate.controlapi.service.llm.media.MediaInferenceService.ImageResult;
import ru.agimate.controlapi.service.llm.media.MediaInferenceService.MediaCall;
import ru.agimate.controlapi.service.llm.media.MediaTransport.GeneratedImage;
import ru.agimate.controlapi.service.usage.LlmUsageReport;
import ru.agimate.controlapi.service.usage.UsageMeter;
import ru.agimate.controlapi.storage.FileStorageService.FileContent;
import ru.agimate.controlapi.storage.FileLink;
import ru.agimate.controlapi.storage.FileStorageService;
import ru.agimate.controlapi.storage.NewFile;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("MediaInferenceService — генерация и зрение через модель-инструмент")
class MediaInferenceServiceTest {

    private static final byte[] PNG_BYTES = new byte[]{(byte) 0x89, 'P', 'N', 'G'};
    private static final String PNG_DATA_URI =
            "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG_BYTES);

    private final UUID userId = UUID.randomUUID();
    private final UUID agentId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final MediaCall call = new MediaCall(userId, agentId, sessionId, runId, "tool:tc-42");

    @Mock
    private LlmCredentialsResolver credentialsResolver;
    @Mock
    private MediaInferenceHttp http;
    @Mock
    private FileStorageService fileStorageService;
    @Mock
    private UsageMeter usageMeter;

    private final StubEndpointTransport endpoint = new StubEndpointTransport();

    private MediaInferenceService service;

    @BeforeEach
    void setUp() {
        // Реальный CHAT_MODALITIES поверх замоканного http: тесты проверяют тело запроса, а не диспетчер.
        MediaTransportRegistry transports =
                new MediaTransportRegistry(List.of(new ChatModalitiesTransport(http), endpoint));
        service = new MediaInferenceService(
                credentialsResolver, http, transports, fileStorageService, usageMeter);
    }

    /** Диалект, который отдаёт готовый ответ с уже посчитанной провайдером суммой. */
    private static final class StubEndpointTransport implements MediaTransport {

        private GeneratedImage result;

        @Override
        public MediaTransportType type() {
            return MediaTransportType.MEDIA_ENDPOINT;
        }

        @Override
        public GeneratedImage generate(GenerationRequest request) {
            return result;
        }
    }

    private final LlmProvider provider = LlmProvider.builder()
            .id(UUID.randomUUID())
            .name("openrouter")
            .providerType(LlmProviderType.OPENAI_COMPATIBLE)
            .baseUrl("https://openrouter.ai/api/v1")
            .enabled(true)
            .build();

    /** Модель, которой реестр не знает: модальности не объявлены — путь не должен упираться в guard. */
    private ResolvedLlm resolved(String model, Map<String, Object> extraBody) {
        return resolved(model, extraBody, List.of(), List.of());
    }

    private ResolvedLlm resolved(String model, Map<String, Object> extraBody,
                                 List<String> inputModalities, List<String> outputModalities) {
        return new ResolvedLlm(provider, model, "sk-key", extraBody,
                inputModalities, outputModalities, Map.of(), false);
    }

    private static Map<String, Object> imageResponse(String text) {
        return imageResponse(text, PNG_DATA_URI);
    }

    private static Map<String, Object> imageResponse(String text, String dataUri) {
        return Map.of(
                "choices", List.of(Map.of("message", Map.of(
                        "content", text,
                        "images", List.of(Map.of(
                                "type", "image_url",
                                "image_url", Map.of("url", dataUri)))))),
                "usage", Map.of("prompt_tokens", 10, "completion_tokens", 1290));
    }

    @Nested
    @DisplayName("generateImage")
    class GenerateImage {

        @Test
        @DisplayName("happy path: тело с modalities и extra_body, байты в storage, usage учтён")
        void happyPath() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.IMAGE))
                    .thenReturn(resolved("img-model", Map.of("provider", Map.of("only", List.of("google")))));
            when(http.chatCompletions(eq(provider), eq("sk-key"), any()))
                    .thenReturn(imageResponse("готово"));
            StoredFile stored = StoredFile.builder().id(UUID.randomUUID()).mime("image/png").build();
            when(fileStorageService.store(any(NewFile.class), any())).thenReturn(stored);

            ImageResult result = service.generateImage(call, "нарисуй кота", List.of());

            ArgumentCaptor<NewFile> spec = ArgumentCaptor.forClass(NewFile.class);
            verify(fileStorageService).store(spec.capture(), any());
            assertEquals(userId, spec.getValue().userId());
            // Файл породил конкретный агент — провенанс проставляется.
            assertEquals(agentId, spec.getValue().agentId());
            assertEquals("media:img-model", spec.getValue().origin());
            assertEquals("image/png", spec.getValue().mime());
            assertEquals(PNG_BYTES.length, spec.getValue().sizeBytes());
            // Имени у сгенерированной картинки нет, выдумывать его нельзя.
            assertNull(spec.getValue().name());
            assertEquals(stored, result.file());
            assertEquals("готово", result.text());

            @SuppressWarnings("unchecked")
            ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
            verify(http).chatCompletions(eq(provider), eq("sk-key"), body.capture());
            assertEquals("img-model", body.getValue().get("model"));
            assertEquals(List.of("image", "text"), body.getValue().get("modalities"));
            assertEquals(Map.of("only", List.of("google")), body.getValue().get("provider"));
            assertEquals(List.of(Map.of("role", "user", "content", "нарисуй кота")),
                    body.getValue().get("messages"));

            ArgumentCaptor<LlmUsageReport> usage =
                    ArgumentCaptor.forClass(LlmUsageReport.class);
            verify(usageMeter).recordLlm(usage.capture());
            assertEquals("tool:tc-42", usage.getValue().callId());
            assertEquals(runId, usage.getValue().runId());
            assertEquals(agentId, usage.getValue().agentId());
            assertEquals(1290, usage.getValue().outputTokens());
            assertEquals(provider.getId(), usage.getValue().providerId());
            assertEquals(LlmPurpose.IMAGE, usage.getValue().purpose());
            assertNull(usage.getValue().reportedCostRub(),
                    "chat/completions суммы не сообщает — цену решает прайсер");
        }

        @Test
        @DisplayName("провайдер сообщил сумму — она едет в отчёт как есть")
        void reportedCostReachesTheReport() {
            provider.setMediaTransport(MediaTransportType.MEDIA_ENDPOINT);
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.IMAGE))
                    .thenReturn(resolved("img-model", Map.of()));
            endpoint.result = new GeneratedImage(PNG_BYTES, "image/png", "",
                    new ChatCompletionsHttp.Usage(0, 0, null), new BigDecimal("3.500000"));
            when(fileStorageService.store(any(NewFile.class), any()))
                    .thenReturn(StoredFile.builder().id(UUID.randomUUID()).build());

            service.generateImage(call, "нарисуй кота", List.of());

            ArgumentCaptor<LlmUsageReport> usage = ArgumentCaptor.forClass(LlmUsageReport.class);
            verify(usageMeter).recordLlm(usage.capture());
            assertEquals(LlmPurpose.IMAGE, usage.getValue().purpose());
            assertEquals(0, new BigDecimal("3.5").compareTo(usage.getValue().reportedCostRub()),
                    "медиаэндпойнт считает в деньгах — сумма не теряется в логе");
        }

        @Test
        @DisplayName("непрозрачный PNG от модели ложится в storage JPEG'ом")
        void opaquePngStoredAsJpeg() {
            byte[] png = JpegRecompressorTest.photoLikePng(BufferedImage.TYPE_INT_RGB);
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.IMAGE))
                    .thenReturn(resolved("img-model", Map.of()));
            when(http.chatCompletions(any(), anyString(), any())).thenReturn(imageResponse("",
                    "data:image/png;base64," + Base64.getEncoder().encodeToString(png)));
            when(fileStorageService.store(any(NewFile.class), any()))
                    .thenReturn(StoredFile.builder().id(UUID.randomUUID()).build());

            service.generateImage(call, "нарисуй кота", List.of());

            ArgumentCaptor<NewFile> spec = ArgumentCaptor.forClass(NewFile.class);
            verify(fileStorageService).store(spec.capture(), any());
            assertEquals("image/jpeg", spec.getValue().mime());
            assertTrue(spec.getValue().sizeBytes() < png.length);
        }

        @Test
        @DisplayName("отказ модели (текст без картинки): file=null, текст — результат; usage учтён")
        void refusalReturnsTextOnly() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.IMAGE))
                    .thenReturn(resolved("img-model", Map.of()));
            when(http.chatCompletions(any(), anyString(), any())).thenReturn(Map.of(
                    "choices", List.of(Map.of("message", Map.of("content", "не буду рисовать")))));

            ImageResult result = service.generateImage(call, "нарисуй запрещённое", List.of());

            assertNull(result.file());
            assertEquals("не буду рисовать", result.text());
            verify(fileStorageService, never()).store(any(), any());
            // usage в ответе не было — нули, но факт вызова учтён
            ArgumentCaptor<LlmUsageReport> usage =
                    ArgumentCaptor.forClass(LlmUsageReport.class);
            verify(usageMeter).recordLlm(usage.capture());
            assertEquals(0, usage.getValue().outputTokens());
            assertEquals(LlmPurpose.IMAGE, usage.getValue().purpose());
        }

        @Test
        @DisplayName("edit-режим: исходник уезжает data-URI-частью рядом с промптом")
        void editSendsSourceImage() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.IMAGE))
                    .thenReturn(resolved("img-model", Map.of()));
            stubOpenImage("agf_src", "image/jpeg", new byte[]{1, 2, 3});
            when(http.chatCompletions(any(), anyString(), any())).thenReturn(imageResponse(""));
            when(fileStorageService.store(any(NewFile.class), any()))
                    .thenReturn(StoredFile.builder().id(UUID.randomUUID()).build());

            service.generateImage(call, "сделай фон синим", List.of("agf_src"));

            List<?> content = capturedContent();
            assertEquals(Map.of("type", "text", "text", "сделай фон синим"), content.get(0));
            assertEquals(imagePart("image/jpeg", new byte[]{1, 2, 3}), content.get(1));
        }

        @Test
        @DisplayName("композиция: картинки уезжают частями в порядке списка")
        void combineSendsAllSourcesInOrder() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.IMAGE))
                    .thenReturn(resolved("img-model", Map.of()));
            stubOpenImage("agf_a", "image/png", new byte[]{1});
            stubOpenImage("agf_b", "image/jpeg", new byte[]{2});
            when(http.chatCompletions(any(), anyString(), any())).thenReturn(imageResponse(""));
            when(fileStorageService.store(any(NewFile.class), any()))
                    .thenReturn(StoredFile.builder().id(UUID.randomUUID()).build());

            service.generateImage(call, "человека с image 1 в сцену image 2",
                    List.of("agf_a", "agf_b"));

            List<?> content = capturedContent();
            assertEquals(3, content.size());
            assertEquals(Map.of("type", "text", "text", "человека с image 1 в сцену image 2"),
                    content.get(0));
            assertEquals(imagePart("image/png", new byte[]{1}), content.get(1));
            assertEquals(imagePart("image/jpeg", new byte[]{2}), content.get(2));
        }

        @Test
        @DisplayName("модели нет в реестре (модальности не объявлены) — вызов идёт, guard не мешает")
        void unknownModalitiesPassTheGuard() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.IMAGE))
                    .thenReturn(resolved("hand-typed-model", Map.of(), List.of(), List.of()));
            when(http.chatCompletions(any(), anyString(), any())).thenReturn(imageResponse(""));
            when(fileStorageService.store(any(NewFile.class), any()))
                    .thenReturn(StoredFile.builder().id(UUID.randomUUID()).build());

            service.generateImage(call, "нарисуй кота", List.of());

            verify(http).chatCompletions(any(), anyString(), any());
        }

        @Test
        @DisplayName("больше четырёх входных картинок — отказ до HTTP-вызова")
        void rejectsTooManySources() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.IMAGE))
                    .thenReturn(resolved("img-model", Map.of()));

            MediaInferenceException e = assertThrows(MediaInferenceException.class,
                    () -> service.generateImage(call, "склей",
                            List.of("agf_1", "agf_2", "agf_3", "agf_4", "agf_5")));

            assertTrue(e.getMessage().contains("too many input images"), e.getMessage());
            verify(http, never()).chatCompletions(any(), anyString(), any());
        }

        @Test
        @DisplayName("суммарный бюджет входных картинок — отказ до HTTP-вызова")
        void rejectsOversizedTotal() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.IMAGE))
                    .thenReturn(resolved("img-model", Map.of()));
            byte[] big = new byte[13 * 1024 * 1024];
            stubOpenImage("agf_a", "image/png", big);
            stubOpenImage("agf_b", "image/png", big);

            MediaInferenceException e = assertThrows(MediaInferenceException.class,
                    () -> service.generateImage(call, "склей", List.of("agf_a", "agf_b")));

            assertTrue(e.getMessage().contains("too large together"), e.getMessage());
            verify(http, never()).chatCompletions(any(), anyString(), any());
        }

        private List<?> capturedContent() {
            @SuppressWarnings("unchecked")
            ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
            verify(http).chatCompletions(any(), anyString(), body.capture());
            return (List<?>) ((Map<?, ?>) ((List<?>) body.getValue().get("messages")).get(0))
                    .get("content");
        }
    }

    @Nested
    @DisplayName("describeImage")
    class DescribeImage {

        @Test
        @DisplayName("вопрос + data-URI картинки → текст ответа; usage учтён")
        void happyPath() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.VISION))
                    .thenReturn(resolved("vision-model", Map.of()));
            stubOpenImage("agf_img", "image/png", PNG_BYTES);
            when(http.chatCompletions(any(), anyString(), any())).thenReturn(Map.of(
                    "choices", List.of(Map.of("message", Map.of("content", "на фото кот"))),
                    "usage", Map.of("prompt_tokens", 300, "completion_tokens", 20)));

            String answer = service.describeImage(call, "agf_img", "кто на фото?");

            assertEquals("на фото кот", answer);
            ArgumentCaptor<LlmUsageReport> usage = ArgumentCaptor.forClass(LlmUsageReport.class);
            verify(usageMeter).recordLlm(usage.capture());
            assertEquals(LlmPurpose.VISION, usage.getValue().purpose());
            assertEquals(300, usage.getValue().inputTokens());
            assertEquals(20, usage.getValue().outputTokens());
            assertNull(usage.getValue().reportedCostRub(),
                    "chat/completions суммы не сообщает — цену решает прайсер");
        }

        @Test
        @DisplayName("не-image файл отвергается до HTTP-вызова")
        void rejectsNonImage() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.VISION))
                    .thenReturn(resolved("vision-model", Map.of()));
            stubOpenFile("agf_doc", "application/pdf", new byte[]{1}, 1L);

            MediaInferenceException e = assertThrows(MediaInferenceException.class,
                    () -> service.describeImage(call, "agf_doc", null));

            assertTrue(e.getMessage().contains("not an image"), e.getMessage());
            verify(http, never()).chatCompletions(any(), anyString(), any());
        }

        @Test
        @DisplayName("слишком большая картинка отвергается до чтения байтов")
        void rejectsOversized() {
            when(credentialsResolver.resolveFor(agentId, userId, LlmPurpose.VISION))
                    .thenReturn(resolved("vision-model", Map.of()));
            stubOpenFile("agf_big", "image/png", PNG_BYTES, 21L * 1024 * 1024);

            assertThrows(MediaInferenceException.class,
                    () -> service.describeImage(call, "agf_big", null));
            verify(http, never()).chatCompletions(any(), anyString(), any());
        }
    }

    private static Map<String, Object> imagePart(String mime, byte[] bytes) {
        return Map.of("type", "image_url", "image_url", Map.of(
                "url", "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes)));
    }

    private void stubOpenImage(String fileId, String mime, byte[] bytes) {
        stubOpenFile(fileId, mime, bytes, (long) bytes.length);
    }

    private void stubOpenFile(String fileId, String mime, byte[] bytes, Long sizeBytes) {
        StoredFile file = StoredFile.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .mime(mime)
                .sizeBytes(sizeBytes)
                .build();
        InputStream content = new ByteArrayInputStream(bytes);
        when(fileStorageService.open(userId, fileId)).thenReturn(new FileContent(FileLink.of(file), file.getSizeBytes(), content));
    }
}
