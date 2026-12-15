package ru.agimate.controlapi.grpc.support;

import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import ru.agimate.common.rest.error.BadRequestStatusException;
import ru.agimate.common.rest.error.ConflictStatusException;
import ru.agimate.common.rest.error.ForbiddenStatusException;
import ru.agimate.common.rest.error.NotFoundStatusException;
import ru.agimate.common.rest.error.ValidationErrorStatusException;
import ru.agimate.controlapi.database.enums.UsageWindowKind;
import ru.agimate.controlapi.service.dto.MessageError;
import ru.agimate.controlapi.service.llm.QuotaExceededException;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("GrpcSupport.handleError")
class GrpcSupportTest {

    private static Throwable mapped(Exception e) {
        AtomicReference<Throwable> ref = new AtomicReference<>();
        StreamObserver<Object> observer = new StreamObserver<>() {
            @Override
            public void onNext(Object value) {
            }

            @Override
            public void onError(Throwable t) {
                ref.set(t);
            }

            @Override
            public void onCompleted() {
            }
        };
        GrpcSupport.handleError(e, observer, "ctx");
        return ref.get();
    }

    private static Status.Code code(Exception e) {
        Throwable t = mapped(e);
        assertTrue(t instanceof StatusRuntimeException, "ожидался StatusRuntimeException, был " + t);
        return ((StatusRuntimeException) t).getStatus().getCode();
    }

    @Test
    @DisplayName("доменные исключения → ожидаемые gRPC-статусы (единое супермножество для всех RPC)")
    void mapsDomainExceptions() {
        assertEquals(Status.Code.NOT_FOUND, code(new NotFoundStatusException("x")));
        assertEquals(Status.Code.PERMISSION_DENIED, code(new ForbiddenStatusException("x")));
        assertEquals(Status.Code.ABORTED, code(new ConflictStatusException("x")));
        assertEquals(Status.Code.INVALID_ARGUMENT, code(new BadRequestStatusException("x")));
        assertEquals(Status.Code.INVALID_ARGUMENT, code(new ValidationErrorStatusException("f", "x")));
        assertEquals(Status.Code.RESOURCE_EXHAUSTED, code(new QuotaExceededException("x")));
    }

    @Test
    @DisplayName("неизвестная ошибка → INTERNAL")
    void unknownToInternal() {
        assertEquals(Status.Code.INTERNAL, code(new IllegalStateException("boom")));
    }

    @Test
    @DisplayName("уже-gRPC StatusRuntimeException пробрасывается как есть")
    void passthroughStatusRuntimeException() {
        StatusRuntimeException sre = Status.UNAUTHENTICATED.withDescription("no").asRuntimeException();
        assertSame(sre, mapped(sre));
    }

    @Test
    @DisplayName("квота с дескриптором → trailers agimate-error-code и agimate-error-params")
    void quotaCarriesErrorTrailers() {
        QuotaExceededException e = new QuotaExceededException("лимит", UsageWindowKind.FIVE_HOURS,
                new MessageError("plan.quota_exceeded", Map.of("window", "FIVE_HOURS")));

        StatusRuntimeException sre = (StatusRuntimeException) mapped(e);

        assertEquals(Status.Code.RESOURCE_EXHAUSTED, sre.getStatus().getCode());
        assertEquals("лимит", sre.getStatus().getDescription());
        assertEquals("plan.quota_exceeded",
                sre.getTrailers().get(Metadata.Key.of("agimate-error-code", Metadata.ASCII_STRING_MARSHALLER)));
        assertEquals("{\"window\":\"FIVE_HOURS\"}",
                sre.getTrailers().get(Metadata.Key.of("agimate-error-params", Metadata.ASCII_STRING_MARSHALLER)));
    }

    @Test
    @DisplayName("квота без дескриптора → статус без trailers (как у прежних доменных ошибок)")
    void quotaWithoutErrorHasNoTrailers() {
        StatusRuntimeException sre = (StatusRuntimeException) mapped(new QuotaExceededException("лимит"));

        assertNull(sre.getTrailers());
    }
}
