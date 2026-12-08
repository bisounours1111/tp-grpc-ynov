package com.ynov.shop.order.client;

import io.grpc.Status;

/** Échec d'un appel vers un autre service : conserve le code gRPC d'origine et le service en cause. */
public class RemoteServiceException extends RuntimeException {

    private final String source;

    private final Status status;

    public RemoteServiceException(String source, Status status) {
        super(source + ": " + status.getCode()
                + ((status.getDescription() != null) ? " - " + status.getDescription() : ""), status.getCause());
        this.source = source;
        this.status = status;
    }

    public String getSource() {
        return this.source;
    }

    public Status getStatus() {
        return this.status;
    }
}
