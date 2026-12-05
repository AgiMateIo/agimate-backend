package ru.agimate.controlapi.connectors.internal.media;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.connectors.core.ToolExecutionPolicy;
import ru.agimate.controlapi.connectors.core.ToolUsageMode;
import ru.agimate.controlapi.service.llm.media.MediaInferenceService;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(MockitoExtension.class)
@DisplayName("MediaConnectorService")
class MediaConnectorServiceTest {

    @Mock
    private MediaInferenceService mediaInferenceService;

    private MediaConnectorService handler;

    @BeforeEach
    void setUp() {
        handler = new MediaConnectorService(new MediaToolService(mediaInferenceService));
    }

    @Test
    @DisplayName("все тулы — LLM: расход приходит LLM-путём и не списывается повторно")
    void everyToolIsLlm() {
        for (String tool : handler.getTools().keySet()) {
            assertEquals(ToolUsageMode.LLM, handler.usageMode(tool), tool);
        }
    }

    @Test
    @DisplayName("генерация, редактирование, склейка и чтение — LLM")
    void imageToolsAreLlm() {
        assertEquals(ToolUsageMode.LLM, handler.usageMode("gen_image"));
        assertEquals(ToolUsageMode.LLM, handler.usageMode("edit_image"));
        assertEquals(ToolUsageMode.LLM, handler.usageMode("combine_images"));
        assertEquals(ToolUsageMode.LLM, handler.usageMode("read_image"));
    }

    @Test
    @DisplayName("генерация и редактирование невоспроизводимы: повтор оплатил бы провайдера дважды")
    void generationIsNonReplayable() {
        for (String tool : List.of("gen_image", "edit_image", "combine_images")) {
            ToolExecutionPolicy policy = handler.executionPolicy(tool, Map.of());

            assertEquals(ToolExecutionPolicy.Kind.NON_REPLAYABLE, policy.kind(), tool);
            // Worst case of the transport is about 72 minutes (a 20-minute poll budget, a possible
            // one-read-timeout overshoot, a 25-minute read and a 2-minute image fetch); a shorter
            // deadline would drop a late, already-paid image.
            assertEquals(Duration.ofMinutes(90), policy.executionTimeout(), tool);
        }
    }

    @Test
    @DisplayName("чтение картинки и неизвестный тул воспроизводимы")
    void visionIsReplayable() {
        assertEquals(ToolExecutionPolicy.replayable(),
                handler.executionPolicy("read_image", Map.of()));
        assertEquals(ToolExecutionPolicy.replayable(),
                handler.executionPolicy("unknown_tool", Map.of()));
    }
}
