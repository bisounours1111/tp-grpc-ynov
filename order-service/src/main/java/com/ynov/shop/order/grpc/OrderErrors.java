package com.ynov.shop.order.grpc;

import com.ynov.shop.order.client.RemoteServiceException;
import com.ynov.shop.order.service.InvalidOrderException;
import com.ynov.shop.order.service.OrderNotFoundException;
import com.ynov.shop.order.v1.OrderError;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;

/**
 * Traduction des exceptions en statuts gRPC. Une erreur venant d'un autre service garde son code d'origine ; le
 * service en cause est indiqué dans la description et dans le trailer {@code x-error-source}.
 */
final class OrderErrors {

    static final String SELF = "order-service";

    static final Metadata.Key<String> SOURCE_KEY = Metadata.Key.of("x-error-source",
            Metadata.ASCII_STRING_MARSHALLER);

    private OrderErrors() {
    }

    static StatusRuntimeException toStatusException(Throwable ex) {
        Status status = status(ex);
        Metadata trailers = new Metadata();
        trailers.put(SOURCE_KEY, source(ex));
        return status.asRuntimeException(trailers);
    }

    static OrderError toOrderError(Throwable ex) {
        Status status = status(ex);
        return OrderError.newBuilder()
            .setCode(status.getCode().name())
            .setMessage(status.getDescription() != null ? status.getDescription() : "")
            .setSource(source(ex))
            .build();
    }

    private static Status status(Throwable ex) {
        if (ex instanceof RemoteServiceException remote) {
            String description = remote.getStatus().getDescription();
            return Status.fromCode(remote.getStatus().getCode())
                .withDescription("[" + remote.getSource() + "] " + (description != null ? description
                        : remote.getStatus().getCode().name()));
        }
        if (ex instanceof InvalidOrderException) {
            return Status.INVALID_ARGUMENT.withDescription(ex.getMessage());
        }
        if (ex instanceof ArithmeticException) {
            return Status.INVALID_ARGUMENT.withDescription("Montant de la commande trop élevé");
        }
        if (ex instanceof OrderNotFoundException) {
            return Status.NOT_FOUND.withDescription(ex.getMessage());
        }
        return Status.INTERNAL.withDescription("Erreur interne : " + ex.getMessage()).withCause(ex);
    }

    private static String source(Throwable ex) {
        return (ex instanceof RemoteServiceException remote) ? remote.getSource() : SELF;
    }
}
