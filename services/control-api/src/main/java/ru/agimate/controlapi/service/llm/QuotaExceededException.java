package ru.agimate.controlapi.service.llm;

import ru.agimate.controlapi.database.enums.SlidingWindow;

/**
 * The LLM token quota is exhausted. A domain exception (not a {@code *StatusException} — those live
 * at the HTTP boundary): the gRPC boundary maps it to {@code RESOURCE_EXHAUSTED}, and the message
 * reaches the user as the run's ERROR message — so the text is written for a human.
 */
public class QuotaExceededException extends RuntimeException {

    private final SlidingWindow window;

    public QuotaExceededException(String message) {
        this(message, null);
    }

    public QuotaExceededException(String message, SlidingWindow window) {
        super(message);
        this.window = window;
    }

    /**
     * The plan window the user must outlast: the farther one when both are exhausted. {@code null}
     * when the refusal is not bound to a plan window, as with a provider quota.
     */
    public SlidingWindow getWindow() {
        return window;
    }
}
