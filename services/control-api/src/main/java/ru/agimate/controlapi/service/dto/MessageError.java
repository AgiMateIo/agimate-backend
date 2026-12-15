package ru.agimate.controlapi.service.dto;

import java.util.Map;

/**
 * Machine-readable descriptor of a user-facing error message: {@code code} is a stable dotted
 * string, {@code params} a flat map of identifiers and timestamps. Channels decide from it how to
 * present the message; {@code text} stays the human-readable fallback
 * (docs/decisions/message-error-codes.md).
 */
public record MessageError(String code, Map<String, String> params) {

    public MessageError {
        params = params == null ? Map.of() : Map.copyOf(params);
    }
}
