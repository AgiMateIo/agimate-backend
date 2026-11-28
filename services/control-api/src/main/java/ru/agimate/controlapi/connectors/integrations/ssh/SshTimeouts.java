package ru.agimate.controlapi.connectors.integrations.ssh;

import ru.agimate.controlapi.connectors.core.ConnectorException;

import java.math.BigInteger;

/**
 * Coercion of a tool's timeout argument, shared by the command and the file transfer: absent means the
 * caller's default, an integral number or numeric string is accepted, and anything else is rejected
 * rather than silently truncated.
 */
final class SshTimeouts {

    private static final int MIN_TIMEOUT_SECONDS = 1;
    private static final int MAX_TIMEOUT_SECONDS = 1800;

    private SshTimeouts() {
    }

    static int coerce(Object raw, int defaultSeconds, String errorMessage) {
        if (raw == null) {
            return defaultSeconds;
        }
        Long seconds = null;
        if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long) {
            seconds = ((Number) raw).longValue();
        } else if (raw instanceof BigInteger value) {
            seconds = value.bitLength() < Long.SIZE ? value.longValue() : null;
        } else if (raw instanceof String value) {
            String trimmed = value.trim();
            if (!trimmed.isEmpty()) {
                try {
                    seconds = Long.parseLong(trimmed);
                } catch (NumberFormatException e) {
                    throw new ConnectorException(errorMessage);
                }
            }
        }
        if (seconds == null || seconds < MIN_TIMEOUT_SECONDS || seconds > MAX_TIMEOUT_SECONDS) {
            throw new ConnectorException(errorMessage);
        }
        return (int) (long) seconds;
    }
}
