package ru.agimate.agentworker.agent.error;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Machine-readable descriptor of a user-facing error message, carried from a failed control-api
 * RPC to the run's ERROR message. DBOS checkpoints serialize it via Java serialization, so it is a
 * plain record of strings; the worker only passes it through without interpreting it.
 */
public record ErrorNotice(String code, Map<String, String> params) implements Serializable {

    public ErrorNotice {
        params = params == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }
}
