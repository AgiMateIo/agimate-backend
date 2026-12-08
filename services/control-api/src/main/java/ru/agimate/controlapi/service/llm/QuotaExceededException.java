package ru.agimate.controlapi.service.llm;

import ru.agimate.controlapi.database.enums.UsageWindowKind;

/**
 * A quota is exhausted: the plan's window limit, a cap on one of its slices, or a platform
 * provider's wallet. A domain exception (not a {@code *StatusException} — those live at the HTTP
 * boundary): the gRPC boundary maps it to {@code RESOURCE_EXHAUSTED}, and the message reaches the
 * user as the run's ERROR message — so the text is written for a human.
 */
public class QuotaExceededException extends RuntimeException {

    private final UsageWindowKind window;

    public QuotaExceededException(String message) {
        this(message, null);
    }

    public QuotaExceededException(String message, UsageWindowKind window) {
        super(message);
        this.window = window;
    }

    /**
     * The plan window the user must outlast: the farther one when both are exhausted. {@code null}
     * when several provider wallets were refused together and no single window is to blame.
     */
    public UsageWindowKind getWindow() {
        return window;
    }
}
