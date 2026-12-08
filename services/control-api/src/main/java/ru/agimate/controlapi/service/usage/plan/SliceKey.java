package ru.agimate.controlapi.service.usage.plan;

import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageResource;

/**
 * One spend slice: the grouping key of a usage aggregate and the shape a plan cap is matched
 * against. The purpose stays a {@code String} because it is read from stored {@code model_purpose}
 * values and compared with them; {@link #llm(LlmPurpose)} converts the enum the same way the meter
 * stores it, so a cap row and an aggregate row always merge on the same key.
 */
public record SliceKey(UsageResource resource, String modelPurpose, String connectorCode,
                       String toolName) {

    public static SliceKey llm(LlmPurpose purpose) {
        return new SliceKey(UsageResource.LLM, purpose.name(), null, null);
    }

    public static SliceKey tool(String connectorCode, String toolName) {
        return new SliceKey(UsageResource.TOOL, null, connectorCode, toolName);
    }
}
