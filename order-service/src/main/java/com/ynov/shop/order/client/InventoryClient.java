package com.ynov.shop.order.client;

import java.util.concurrent.TimeUnit;

import com.ynov.shop.inventory.v1.InventoryServiceGrpc.InventoryServiceBlockingStub;
import com.ynov.shop.inventory.v1.ReleaseReservationRequest;
import com.ynov.shop.inventory.v1.ReserveRequest;
import com.ynov.shop.inventory.v1.ReserveResponse;
import io.grpc.StatusRuntimeException;
import org.springframework.stereotype.Component;

@Component
public class InventoryClient {

    public static final String SOURCE = "inventory-service";

    private final InventoryServiceBlockingStub stub;

    private final ClientsProperties properties;

    public InventoryClient(InventoryServiceBlockingStub stub, ClientsProperties properties) {
        this.stub = stub;
        this.properties = properties;
    }

    /** Réserve sous une clé choisie par l'appelant : en cas de timeout, on peut quand même l'annuler. */
    public ReserveResponse reserve(String reservationId, String sku, int quantity) {
        try {
            return withDeadline().reserve(ReserveRequest.newBuilder()
                .setReservationId(reservationId)
                .setSku(sku)
                .setQuantity(quantity)
                .build());
        }
        catch (StatusRuntimeException ex) {
            throw new RemoteServiceException(SOURCE, ex.getStatus());
        }
    }

    public void release(String reservationId) {
        try {
            withDeadline()
                .releaseReservation(ReleaseReservationRequest.newBuilder().setReservationId(reservationId).build());
        }
        catch (StatusRuntimeException ex) {
            throw new RemoteServiceException(SOURCE, ex.getStatus());
        }
    }

    private InventoryServiceBlockingStub withDeadline() {
        return this.stub.withDeadlineAfter(this.properties.timeout().toMillis(), TimeUnit.MILLISECONDS);
    }
}
