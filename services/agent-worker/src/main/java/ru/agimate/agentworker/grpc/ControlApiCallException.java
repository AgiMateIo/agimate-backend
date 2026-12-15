package ru.agimate.agentworker.grpc;

import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;
import ru.agimate.agentworker.agent.error.ErrorNotice;
import ru.agimate.common.util.JsonUtils;

import java.util.Map;

/**
 * Serializable carrier of a failed control-api RPC. DBOS persists workflow/step failures via Java
 * serialization ({@code WireThrowable}), and {@link io.grpc.StatusRuntimeException} holds the
 * non-serializable {@link io.grpc.Status} — letting it escape a workflow crashes error recording
 * and masks the real failure. No cause is attached (it would drag the gRPC internals into the same
 * serialization); {@link AgentWorkerClient} logs the original exception at the call site.
 */
@Slf4j
public class ControlApiCallException extends RuntimeException {

    /**
     * Pinned to the UID computed before the error descriptor was added: DBOS {@code WireThrowable}
     * serializes this exception with Java serialization, so old and new records must stay readable
     * by both versions.
     */
    private static final long serialVersionUID = -5986999490753923152L;

    private static final Metadata.Key<String> ERROR_CODE_KEY =
            Metadata.Key.of("agimate-error-code", Metadata.ASCII_STRING_MARSHALLER);
    private static final Metadata.Key<String> ERROR_PARAMS_KEY =
            Metadata.Key.of("agimate-error-params", Metadata.ASCII_STRING_MARSHALLER);

    private final Status.Code code;
    private final String description;
    /** Descriptor of the refused call; transient — it is consumed inside the step before serialization. */
    private final transient ErrorNotice error;

    public ControlApiCallException(String rpc, Status status) {
        this(rpc, status, null);
    }

    public ControlApiCallException(String rpc, StatusRuntimeException e) {
        this(rpc, e.getStatus(), errorFrom(e.getTrailers()));
    }

    private ControlApiCallException(String rpc, Status status, ErrorNotice error) {
        super(rpc + ": " + status.getCode()
                + (status.getDescription() != null ? " — " + status.getDescription() : ""));
        this.code = status.getCode();
        this.description = status.getDescription();
        this.error = error;
    }

    /** gRPC status code of the failed call ({@code Status.Code} is an enum — serializable). */
    public Status.Code code() {
        return code;
    }

    /**
     * Raw status description without the {@code "rpc: CODE — "} prefix — the server-authored text.
     * Used to surface user-facing notices (e.g. a quota RESOURCE_EXHAUSTED message) verbatim.
     */
    public String description() {
        return description;
    }

    /**
     * Machine-readable descriptor carried in the status trailers, or {@code null} when the server
     * sent none or it could not be parsed.
     */
    public ErrorNotice error() {
        return error;
    }

    private static ErrorNotice errorFrom(Metadata trailers) {
        if (trailers == null) {
            return null;
        }
        String code = trailers.get(ERROR_CODE_KEY);
        if (code == null || code.isBlank()) {
            return null;
        }
        String paramsJson = trailers.get(ERROR_PARAMS_KEY);
        Map<String, String> params = Map.of();
        if (paramsJson != null && !paramsJson.isBlank()) {
            try {
                Map<String, String> parsed = JsonUtils.readValue(paramsJson, JsonUtils.MAP_STRING_TYPE_REFERENCE);
                if (parsed != null) {
                    params = parsed;
                }
            } catch (RuntimeException ex) {
                log.warn("Discarding error descriptor: failed to parse agimate-error-params: {}", ex.getMessage());
                return null;
            }
        }
        return new ErrorNotice(code, params);
    }

    /**
     * Step-retry predicate ({@code StepOptions.withShouldRetry}) keeping the retry layers from
     * multiplying: UNAVAILABLE is retried by {@link AgentWorkerClient} with its own ~63s backoff
     * budget (sized to outlive a control-api restart), so a step retrying it again would wait out
     * the whole budget per attempt. Other transient codes get the step retries.
     */
    public static boolean retriableInStep(Throwable t) {
        return !(t instanceof ControlApiCallException e && e.code() == Status.Code.UNAVAILABLE);
    }
}
