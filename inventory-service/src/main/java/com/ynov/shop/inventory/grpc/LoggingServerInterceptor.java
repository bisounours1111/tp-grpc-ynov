package com.ynov.shop.inventory.grpc;

import io.grpc.ForwardingServerCall.SimpleForwardingServerCall;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;

/**
 * Trace chaque appel reçu (méthode, code de retour, durée) sans toucher au code métier.
 * Enregistré comme intercepteur global : il s'applique à tous les services gRPC de l'application.
 */
@Component
@GlobalServerInterceptor
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LoggingServerInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger("grpc.access");

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call, Metadata headers,
            ServerCallHandler<ReqT, RespT> next) {
        long start = System.nanoTime();
        String method = call.getMethodDescriptor().getFullMethodName();
        ServerCall<ReqT, RespT> logging = new SimpleForwardingServerCall<>(call) {
            @Override
            public void close(Status status, Metadata trailers) {
                long ms = (System.nanoTime() - start) / 1_000_000;
                if (status.isOk()) {
                    log.info("grpc method={} status={} duration={}ms", method, status.getCode(), ms);
                }
                else {
                    log.warn("grpc method={} status={} duration={}ms description=\"{}\"", method, status.getCode(), ms,
                            status.getDescription());
                }
                super.close(status, trailers);
            }
        };
        return next.startCall(logging, headers);
    }
}
