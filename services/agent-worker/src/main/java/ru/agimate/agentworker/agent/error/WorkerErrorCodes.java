package ru.agimate.agentworker.agent.error;

/**
 * Codes of user-facing ERROR notices authored by the worker. The catalogue and parameter contract
 * live in {@code docs/decisions/message-error-codes.md}; consumers ignore codes they do not know.
 */
public final class WorkerErrorCodes {

    public static final String AGENT_STEP_LIMIT_EXCEEDED = "agent.step_limit_exceeded";
    public static final String LLM_MODEL_UNAVAILABLE = "llm.model_unavailable";
    public static final String LLM_AUTH_FAILED = "llm.auth_failed";
    public static final String LLM_CALL_FAILED = "llm.call_failed";
    public static final String LLM_EMPTY_RESPONSE = "llm.empty_response";
    public static final String LLM_RESPONSE_TRUNCATED = "llm.response_truncated";
    public static final String LLM_RESPONSE_FILTERED = "llm.response_filtered";
    public static final String INTERNAL_ERROR = "internal.error";

    private WorkerErrorCodes() {
    }
}
