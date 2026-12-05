package ru.agimate.controlapi.connectors.core;

/**
 * Who pays for a tool call — the axis the central usage gate keys on.
 */
public enum ToolUsageMode {

    /**
     * The connector drives an LLM itself: the spend is charged by the LLM path, so the tool gate must
     * neither check a quota nor charge the call — otherwise it would be counted twice.
     */
    LLM,

    /** The platform pays per call: the quota is checked before the call and the call is charged after it. */
    BILLABLE,

    /** The call costs nothing: neither check nor charge. */
    FREE
}
