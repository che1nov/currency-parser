package ru.study.rates.grpc;

import io.grpc.ForwardingServerCall;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GrpcCallLog implements ServerInterceptor {
    private static final Logger log = LoggerFactory.getLogger(GrpcCallLog.class);
    @Override public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call,
            Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        long started = System.nanoTime();
        return next.startCall(new ForwardingServerCall.SimpleForwardingServerCall<>(call) {
            @Override public void close(Status status, Metadata trailers) {
                log.info("grpc method={} status={} durationMs={}", call.getMethodDescriptor().getFullMethodName(),
                        status.getCode(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                super.close(status, trailers);
            }
        }, headers);
    }
}
