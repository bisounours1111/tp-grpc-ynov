package com.ynov.shop.order.client;

import com.ynov.shop.inventory.v1.InventoryServiceGrpc.InventoryServiceBlockingStub;
import com.ynov.shop.inventory.v1.ReleaseReservationRequest;
import com.ynov.shop.inventory.v1.ReserveRequest;
import com.ynov.shop.inventory.v1.ReserveResponse;
import org.springframework.stereotype.Component;

@Component
public class InventoryClient {

    public static final String SOURCE = "inventory-service";

    private final RemoteCaller<InventoryServiceBlockingStub> caller;

    public InventoryClient(RemoteCaller<InventoryServiceBlockingStub> caller) {
        this.caller = caller;
    }

    /** Réserve sous une clé choisie par l'appelant : en cas de timeout, on peut quand même l'annuler. */
    public ReserveResponse reserve(String reservationId, String sku, int quantity) {
        return this.caller.call((stub) -> stub.reserve(ReserveRequest.newBuilder()
            .setReservationId(reservationId)
            .setSku(sku)
            .setQuantity(quantity)
            .build()));
    }

    public void release(String reservationId) {
        this.caller.call((stub) -> stub
            .releaseReservation(ReleaseReservationRequest.newBuilder().setReservationId(reservationId).build()));
    }
}
