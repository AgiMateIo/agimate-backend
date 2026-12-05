package ru.agimate.controlapi.connectors.internal.media;

import org.springframework.stereotype.Component;
import ru.agimate.controlapi.connectors.core.BaseConnectorHandler;
import ru.agimate.controlapi.connectors.core.InternalConnectorHandler;
import ru.agimate.controlapi.connectors.core.ToolExecutionPolicy;
import ru.agimate.controlapi.connectors.core.ToolUsageMode;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

/**
 * Facade of the media connector: «model as a tool» — generating, editing and reading images with
 * another model, for agents whose chat model cannot do it (docs/connectors/media.md). The tools live
 * in {@link MediaToolService}; model selection, providers and keys are entirely
 * {@code MediaInferenceService}'s business (service/llm) — the connector layer never sees the model
 * registry.
 */
@Component
public class MediaConnectorService extends BaseConnectorHandler implements InternalConnectorHandler {

    public static final String CONNECTOR_CODE = "media";

    /** Generation charges a model call the platform cannot get back — a replay would bill twice. */
    private static final Set<String> GENERATION_TOOLS =
            Set.of("gen_image", "edit_image", "combine_images");

    public MediaConnectorService(MediaToolService toolService) {
        super(toolService);
    }

    @Override
    public String connectorCode() {
        return CONNECTOR_CODE;
    }

    @Override
    public String connectorName() {
        return "Media";
    }

    @Override
    public String connectorDescription() {
        return "Images for agents whose own model can't do them: generating, editing "
                + "and recognising pictures through a separate model.";
    }

    /**
     * Every media tool is a wrapper over an LLM: the spend is charged by the LLM path from
     * {@code MediaInferenceService}, so the tool gate must neither check nor charge it.
     */
    @Override
    public ToolUsageMode usageMode(String toolName) {
        return ToolUsageMode.LLM;
    }

    /**
     * Generation is dispatched at most once: repeating a paid image call after a crash would bill the
     * user twice. Vision is read-only and safe to repeat.
     */
    @Override
    public ToolExecutionPolicy executionPolicy(String toolName, Map<String, Object> input) {
        if (!GENERATION_TOOLS.contains(toolName)) {
            return super.executionPolicy(toolName, input);
        }
        return ToolExecutionPolicy.nonReplayable(
                Duration.ofSeconds(MediaToolService.GENERATION_TIMEOUT_SECONDS));
    }
}
