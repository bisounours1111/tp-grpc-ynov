package com.ynov.shop.order;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.ynov.shop.inventory.v1.InventoryServiceGrpc;
import com.ynov.shop.inventory.v1.ReleaseReservationRequest;
import com.ynov.shop.inventory.v1.ReleaseReservationResponse;
import com.ynov.shop.inventory.v1.ReserveRequest;
import com.ynov.shop.inventory.v1.ReserveResponse;
import com.ynov.shop.inventory.v1.StockLevel;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

/** Double de test de l'inventaire, servi in-process. */
class FakeInventory extends InventoryServiceGrpc.InventoryServiceImplBase {

    final Map<String, Integer> stock = new ConcurrentHashMap<>();

    private final Map<String, ReserveRequest> reservations = new ConcurrentHashMap<>();

    void reset() {
        this.stock.clear();
        this.reservations.clear();
        this.stock.putAll(Map.of("BOOK-001", 10, "BOOK-002", 3, "ELEC-001", 5));
    }

    @Override
    public synchronized void reserve(ReserveRequest request, StreamObserver<ReserveResponse> responseObserver) {
        int available = this.stock.getOrDefault(request.getSku(), 0);
        if (available < request.getQuantity()) {
            responseObserver.onError(Status.FAILED_PRECONDITION
                .withDescription("Stock insuffisant pour " + request.getSku())
                .asRuntimeException());
            return;
        }
        this.stock.put(request.getSku(), available - request.getQuantity());
        String id = UUID.randomUUID().toString();
        this.reservations.put(id, request);
        responseObserver.onNext(ReserveResponse.newBuilder()
            .setReservationId(id)
            .setSku(request.getSku())
            .setReservedQuantity(request.getQuantity())
            .setRemainingQuantity(available - request.getQuantity())
            .build());
        responseObserver.onCompleted();
    }

    @Override
    public synchronized void releaseReservation(ReleaseReservationRequest request,
            StreamObserver<ReleaseReservationResponse> responseObserver) {
        ReserveRequest reservation = this.reservations.remove(request.getReservationId());
        if (reservation == null) {
            responseObserver.onError(Status.NOT_FOUND.asRuntimeException());
            return;
        }
        int level = this.stock.merge(reservation.getSku(), reservation.getQuantity(), Integer::sum);
        responseObserver.onNext(ReleaseReservationResponse.newBuilder()
            .setReservationId(request.getReservationId())
            .setStock(StockLevel.newBuilder().setSku(reservation.getSku()).setQuantity(level))
            .build());
        responseObserver.onCompleted();
    }
}
