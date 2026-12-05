package ru.agimate.controlapi.database.enums;

/**
 * The quantity a quota limits: {@link #POINTS} — the monetary metric shared by LLM and tool usage,
 * {@link #TOKENS} — raw tokens, kept for BYOK providers whose owner thinks in tokens.
 */
public enum QuotaMetric {
    POINTS,
    TOKENS
}
