package ru.agimate.controlapi.database.enums;

/**
 * Purpose of an agent's LLM binding ({@code agent_llms.purpose}): what role the model plays for the
 * agent. Each purpose holds an ordered chain of bindings, and the resolver takes the first eligible
 * one (docs/decisions/agent-llm-purpose-chain.md). {@link #CHAT} is the main model of the agent loop
 * (the one {@code GetLlmCredentials} returns); IMAGE/VISION/AUDIO_* are tool models of the media
 * connector, which additionally require the declared modality.
 */
public enum LlmPurpose {

    /** The main chat model of the agent loop. */
    CHAT,

    /** Image generation and editing ({@code output_modalities ⊇ ["image"]}). */
    IMAGE,

    /** Vision: describing an image from a file ({@code input_modalities ⊇ ["image"]}). */
    VISION,

    /** Speech and voice recognition ({@code input_modalities ⊇ ["audio"]}). */
    AUDIO_IN,

    /** Speech synthesis ({@code output_modalities ⊇ ["audio"]}). */
    AUDIO_OUT,

    /**
     * The platform's own chores over the agent's data — compacting a long conversation, titling a
     * session. Falls back to the agent's CHAT model rather than failing: the chore is the platform's
     * idea, and it must not stop working because nobody configured a model for it.
     */
    ROUTINE;

    /**
     * Stored text to a constant, {@code null} when it is absent or unknown. Stored purposes are
     * read back from the database, so a hand-edited or historical value must not throw on a listing.
     */
    public static LlmPurpose byNameOrNull(String name) {
        if (name == null) {
            return null;
        }
        for (LlmPurpose purpose : values()) {
            if (purpose.name().equals(name)) {
                return purpose;
            }
        }
        return null;
    }

    /**
     * A text purpose speaks chat/completions, where the registry defaults belong. Media endpoints
     * reject them, so the purpose decides — a new text purpose must be added here.
     */
    public boolean isText() {
        return this == CHAT || this == ROUTINE;
    }

    /**
     * A media purpose is served by the media connector; an external-brain agent has no agent loop, so
     * only these purposes are effective for it on the platform source.
     */
    public boolean isMedia() {
        return !isText();
    }
}
