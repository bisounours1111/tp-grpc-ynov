package com.ynov.shop.order;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.ynov.shop.inventory.v1.InventoryServiceGrpc;
import com.ynov.shop.inventory.v1.ReleaseReservationRequest;
import com.ynov.shop.inventory.v1.ReleaseReservationResponse;
import com.ynov.shop.inventory.v1.ReserveRequest;
import com.ynov.shop.inventory.v1.ReserveResponse;
import com.ynov.shop.inventory.v1.StockLevel;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

/**
 * Double de test de l'inventaire, servi in-process. Reprend le contrat des clés de réservation (idempotence,
 * annulation d'une clé inconnue). {@link #reserveDelay} simule un inventaire qui réserve puis répond trop tard.
 */
class FakeInventory extends InventoryServiceGrpc.InventoryServiceImplBase {

    final Map<String, Integer> stock = new ConcurrentHashMap<>();

    private final Map<String, ReserveRequest> reservations = new ConcurrentHashMap<>();

    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();

    volatile Duration reserveDelay = Duration.ZERO;

    void reset() {
        this.stock.clear();
        this.reservations.clear();
        this.cancelled.clear();
        this.reserveDelay = Duration.ZERO;
        this.stock.putAll(Map.of("BOOK-001", 10, "BOOK-002", 3, "ELEC-001", 5));
    }

    @Override
    public void reserve(ReserveRequest request, StreamObserver<ReserveResponse> responseObserver) {
        ReserveResponse response;
        synchronized (this) {
            String key = request.getReservationId();
            if (this.cancelled.contains(key)) {
                responseObserver.onError(Status.ABORTED.withDescription("annulée : " + key).asRuntimeException());
                return;
            }
            int available = this.stock.getOrDefault(request.getSku(), 0);
            if (available < request.getQuantity()) {
                responseObserver.onError(Status.FAILED_PRECONDITION
                    .withDescription("Stock insuffisant pour " + request.getSku())
                    .asRuntimeException());
                return;
            }
            this.stock.put(request.getSku(), available - request.getQuantity());
            this.reservations.put(key, request);
            response = ReserveResponse.newBuilder()
                .setReservationId(key)
                .setSku(request.getSku())
                .setReservedQuantity(request.getQuantity())
                .setRemainingQuantity(available - request.getQuantity())
                .build();
        }
        // La réservation est faite ; la réponse peut arriver après la deadline de l'appelant.
        sleep(this.reserveDelay);
        responseObserver.onNext(response);
        responseObserver.onCompleted();
    }

    @Override
    public synchronized void releaseReservation(ReleaseReservationRequest request,
            StreamObserver<ReleaseReservationResponse> responseObserver) {
        this.cancelled.add(request.getReservationId());
        ReserveRequest reservation = this.reservations.remove(request.getReservationId());
        ReleaseReservationResponse.Builder response = ReleaseReservationResponse.newBuilder()
            .setReservationId(request.getReservationId())
            .setReleased(reservation != null);
        if (reservation != null) {
            int level = this.stock.merge(reservation.getSku(), reservation.getQuantity(), Integer::sum);
            response.setStock(StockLevel.newBuilder().setSku(reservation.getSku()).setQuantity(level));
        }
        responseObserver.onNext(response.build());
        responseObserver.onCompleted();
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
