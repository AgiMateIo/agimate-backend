package ru.agimate.controlapi.connectors.internal.media;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.agimate.controlapi.connectors.core.ToolUsageMode;
import ru.agimate.controlapi.service.llm.media.MediaInferenceService;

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
}
