package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

/**
 * Russian user-facing wording of a quota refusal, shared by the provider and the plan enforcers so
 * the two cannot drift. The run's ERROR message shows it verbatim.
 */
public final class QuotaTexts {

    private QuotaTexts() {
    }

    public static String windowName(UsageWindowKind window) {
        return switch (window) {
            case FIVE_HOURS -> "Пятичасовой";
            case WEEK -> "Недельный";
        };
    }

    public static String purposeName(String purpose) {
        if (purpose == null) {
            return "всех назначений";
        }
        LlmPurpose known = LlmPurpose.byNameOrNull(purpose);
        if (known == null) {
            // The text is only displayed: an unknown stored purpose shows as-is, never crashes.
            return purpose;
        }
        return switch (known) {
            case CHAT -> "чата";
            case IMAGE -> "изображений";
            case VISION -> "распознавания изображений";
            case AUDIO_IN -> "распознавания речи";
            case AUDIO_OUT -> "синтеза речи";
            case ROUTINE -> "служебных задач";
        };
    }

    /** {@code connector.tool} — the way a tool is named in a refusal. */
    public static String toolName(String connectorCode, String toolName) {
        return connectorCode + "." + toolName;
    }
}
