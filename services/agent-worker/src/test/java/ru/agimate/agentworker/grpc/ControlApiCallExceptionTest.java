package ru.agimate.agentworker.grpc;

import io.grpc.Metadata;
import io.grpc.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.agentworker.agent.error.ErrorNotice;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@DisplayName("ControlApiCallException")
class ControlApiCallExceptionTest {

    @Test
    @DisplayName("trailers agimate-error-code/params → ErrorNotice")
    void readsErrorFromTrailers() {
        Metadata trailers = new Metadata();
        trailers.put(Metadata.Key.of("agimate-error-code", Metadata.ASCII_STRING_MARSHALLER),
                "plan.quota_exceeded");
        trailers.put(Metadata.Key.of("agimate-error-params", Metadata.ASCII_STRING_MARSHALLER),
                "{\"window\":\"FIVE_HOURS\",\"scope\":\"PLAN\"}");

        ControlApiCallException e = new ControlApiCallException("GetLlmCredentials",
                Status.RESOURCE_EXHAUSTED.withDescription("лимит").asRuntimeException(trailers));

        assertEquals(new ErrorNotice("plan.quota_exceeded",
                Map.of("window", "FIVE_HOURS", "scope", "PLAN")), e.error());
    }

    @Test
    @DisplayName("нет trailers — error == null")
    void noTrailers() {
        ControlApiCallException e = new ControlApiCallException("GetLlmCredentials",
                Status.RESOURCE_EXHAUSTED.withDescription("лимит").asRuntimeException());
        assertNull(e.error());
    }

    @Test
    @DisplayName("битый JSON параметров — дескриптор отбрасывается, текст остаётся")
    void malformedParamsDropsError() {
        Metadata trailers = new Metadata();
        trailers.put(Metadata.Key.of("agimate-error-code", Metadata.ASCII_STRING_MARSHALLER),
                "plan.quota_exceeded");
        trailers.put(Metadata.Key.of("agimate-error-params", Metadata.ASCII_STRING_MARSHALLER), "{oops");

        ControlApiCallException e = new ControlApiCallException("GetLlmCredentials",
                Status.RESOURCE_EXHAUSTED.withDescription("лимит").asRuntimeException(trailers));

        assertNull(e.error());
        assertEquals("лимит", e.description());
    }

    @Test
    @DisplayName("пустой код — дескриптор отбрасывается")
    void blankCodeDropsError() {
        Metadata trailers = new Metadata();
        trailers.put(Metadata.Key.of("agimate-error-code", Metadata.ASCII_STRING_MARSHALLER), " ");

        ControlApiCallException e = new ControlApiCallException("GetLlmCredentials",
                Status.RESOURCE_EXHAUSTED.withDescription("лимит").asRuntimeException(trailers));

        assertNull(e.error());
    }
}
