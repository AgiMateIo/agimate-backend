package ru.agimate.controlapi.service.usage.plan;

import ru.agimate.controlapi.database.entities.UsagePlanLimit;
import ru.agimate.controlapi.database.enums.UsageResource;

import java.util.Objects;

/**
 * The single rule of which spend rows a plan cap covers, shared by the plan overview and the quota
 * check so the two cannot disagree (docs/decisions/usage-plans.md, «Потолки разрезов»). A row
 * without a resource is a plan-wide limit, not a cap: it covers nothing and is not a group.
 */
public final class PlanCaps {

    private PlanCaps() {
    }

    /** Whether {@code cap} is a ceiling of the rows under {@code key}. */
    public static boolean covers(UsagePlanLimit cap, SliceKey key) {
        if (cap.getResource() == null || cap.getResource() != key.resource()) {
            return false;
        }
        if (isGroup(cap)) {
            return true;
        }
        return switch (cap.getResource()) {
            case LLM -> Objects.equals(cap.getModelPurpose(), key.modelPurpose());
            case TOOL -> Objects.equals(cap.getConnectorCode(), key.connectorCode())
                    && Objects.equals(cap.getToolName(), key.toolName());
        };
    }

    /** Whether {@code cap} applies to its whole resource rather than to one slice of it. */
    public static boolean isGroup(UsagePlanLimit cap) {
        if (cap.getResource() == null) {
            return false;
        }
        return switch (cap.getResource()) {
            case LLM -> cap.getModelPurpose() == null;
            case TOOL -> cap.getConnectorCode() == null && cap.getToolName() == null;
        };
    }
}
