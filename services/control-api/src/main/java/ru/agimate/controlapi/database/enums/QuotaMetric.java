package ru.agimate.controlapi.database.enums;

/**
 * The quantity a quota limits: {@link #POINTS} — the monetary metric shared by LLM and tool usage,
 * {@link #TOKENS} — raw tokens, a provider-wallet choice for an owner who thinks in tokens. A model
 * purpose and a tool are measured in points only.
 */
public enum QuotaMetric {
    POINTS,
    TOKENS
}
