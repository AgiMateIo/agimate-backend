package ru.agimate.controlapi.service.usage;

import ru.agimate.controlapi.database.enums.LlmPurpose;
import ru.agimate.controlapi.database.enums.UsageWindowKind;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Russian user-facing wording of a quota refusal, shared by the provider and the plan enforcers so
 * the two cannot drift. The run's ERROR message shows it verbatim.
 */
public final class QuotaTexts {

    private static final DateTimeFormatter DAY_AND_MONTH =
            DateTimeFormatter.ofPattern("d MMMM", Locale.of("ru"));
    private static final DateTimeFormatter HOUR_AND_MINUTE =
            DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);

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

    /**
     * The moment the quota window frees up, rendered in UTC and shown as-is: {@code Обновится в
     * 13:40 UTC.} on the same day, {@code Обновится 9 декабря, 13:40 UTC.} otherwise. A local-time
     * refusal would need a structured field, which is a separate decision.
     */
    public static String resetMoment(LocalDateTime resetsAt, LocalDateTime now) {
        String time = resetsAt.format(HOUR_AND_MINUTE);
        if (resetsAt.toLocalDate().equals(now.toLocalDate())) {
            return "Обновится в " + time + " UTC.";
        }
        return "Обновится " + resetsAt.format(DAY_AND_MONTH) + ", " + time + " UTC.";
    }
}
