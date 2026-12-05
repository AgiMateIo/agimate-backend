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

    /**
     * Deadline of the whole generation attempt, past which recovery declares the row {@code unknown}.
     * The transport's worst case is a 20-minute poll budget, a possible one-read-timeout overshoot,
     * a 25-minute read and a 2-minute image fetch — about 72 minutes. The tool's own timeout is a
     * display-and-detach budget; the policy deadline must exceed the transport, or a late image
     * would be dropped after the provider was paid.
     */
    static final Duration GENERATION_POLICY_BUDGET = Duration.ofMinutes(90);

    /** Generation pays a model call the platform cannot get back — a replay pays the provider twice. */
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
     * Generation is dispatched at most once: a replay would pay the provider twice and could return a
     * different image. The journal keys on the log row's id, so the charge itself is already
     * idempotent — the repeat is what must not happen. Vision is read-only and safe to repeat.
     */
    @Override
    public ToolExecutionPolicy executionPolicy(String toolName, Map<String, Object> input) {
        if (!GENERATION_TOOLS.contains(toolName)) {
            return super.executionPolicy(toolName, input);
        }
        return ToolExecutionPolicy.nonReplayable(GENERATION_POLICY_BUDGET);
    }
}
