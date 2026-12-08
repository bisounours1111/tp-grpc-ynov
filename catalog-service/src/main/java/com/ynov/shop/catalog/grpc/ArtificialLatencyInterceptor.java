package com.ynov.shop.catalog.grpc;

import java.time.Duration;

import io.grpc.ForwardingServerCallListener.SimpleForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;

/**
 * Rend le catalogue artificiellement lent (recette, scénario 11).
 * Actif uniquement si {@code catalog.artificial-latency} est renseigné, ex :
 * {@code mvn spring-boot:run -Dspring-boot.run.arguments=--catalog.artificial-latency=3s}
 */
@Component
@GlobalServerInterceptor
@ConditionalOnExpression("'${catalog.artificial-latency:}' != ''")
public class ArtificialLatencyInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(ArtificialLatencyInterceptor.class);

    private final Duration latency;

    public ArtificialLatencyInterceptor(@Value("${catalog.artificial-latency}") Duration latency) {
        this.latency = latency;
        log.warn("Latence artificielle activée : {} par appel", latency);
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call, Metadata headers,
            ServerCallHandler<ReqT, RespT> next) {
        return new SimpleForwardingServerCallListener<>(next.startCall(call, headers)) {
            @Override
            public void onHalfClose() {
                try {
                    Thread.sleep(latency);
                }
                catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                super.onHalfClose();
            }
        };
    }
}
