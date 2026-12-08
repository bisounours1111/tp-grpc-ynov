package com.ynov.shop.inventory.grpc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.ynov.shop.common.v1.ItemLine;
import com.ynov.shop.inventory.service.InventoryException;
import com.ynov.shop.inventory.service.StockStore;
import com.ynov.shop.inventory.service.StockStore.Line;
import com.ynov.shop.inventory.service.StockStore.Release;
import com.ynov.shop.inventory.service.StockStore.Reservation;
import com.ynov.shop.inventory.v1.GetStockRequest;
import com.ynov.shop.inventory.v1.InventoryServiceGrpc;
import com.ynov.shop.inventory.v1.ReleaseReservationRequest;
import com.ynov.shop.inventory.v1.ReleaseReservationResponse;
import com.ynov.shop.inventory.v1.ReserveRequest;
import com.ynov.shop.inventory.v1.ReserveResponse;
import com.ynov.shop.inventory.v1.RestockSummary;
import com.ynov.shop.inventory.v1.StockLevel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;

@GrpcService
public class InventoryGrpcService extends InventoryServiceGrpc.InventoryServiceImplBase {

    private final StockStore store;

    public InventoryGrpcService(StockStore store) {
        this.store = store;
    }

    @Override
    public void getStock(GetStockRequest request, StreamObserver<StockLevel> responseObserver) {
        String sku = request.getSku().trim();
        if (sku.isEmpty()) {
            responseObserver.onError(
                    Status.INVALID_ARGUMENT.withDescription("La référence (sku) est obligatoire").asRuntimeException());
            return;
        }
        responseObserver.onNext(stockLevel(sku, this.store.quantity(sku)));
        responseObserver.onCompleted();
    }

    @Override
    public void reserve(ReserveRequest request, StreamObserver<ReserveResponse> responseObserver) {
        try {
            Reservation reservation = this.store.reserve(request.getReservationId(), request.getSku().trim(),
                    request.getQuantity());
            responseObserver.onNext(ReserveResponse.newBuilder()
                .setReservationId(reservation.id())
                .setSku(reservation.sku())
                .setReservedQuantity(reservation.quantity())
                .setRemainingQuantity(reservation.remaining())
                .build());
            responseObserver.onCompleted();
        }
        catch (InventoryException ex) {
            responseObserver.onError(toStatus(ex));
        }
    }

    @Override
    public void releaseReservation(ReleaseReservationRequest request,
            StreamObserver<ReleaseReservationResponse> responseObserver) {
        try {
            Release release = this.store.release(request.getReservationId());
            ReleaseReservationResponse.Builder response = ReleaseReservationResponse.newBuilder()
                .setReservationId(request.getReservationId())
                .setReleased(release.released());
            if (release.released()) {
                response.setStock(stockLevel(release.sku(), release.level()));
            }
            responseObserver.onNext(response.build());
            responseObserver.onCompleted();
        }
        catch (InventoryException ex) {
            responseObserver.onError(toStatus(ex));
        }
    }

    @Override
    public StreamObserver<ItemLine> restock(StreamObserver<RestockSummary> responseObserver) {
        return new StreamObserver<>() {

            private final List<Line> lines = new ArrayList<>();

            @Override
            public void onNext(ItemLine line) {
                this.lines.add(new Line(line.getSku().trim(), line.getQuantity()));
            }

            @Override
            public void onError(Throwable t) {
                // Le client a annulé : rien n'a été appliqué, on abandonne simplement les lignes reçues.
                this.lines.clear();
            }

            @Override
            public void onCompleted() {
                try {
                    // Application en fin de flux : tout ou rien.
                    Map<String, Integer> levels = InventoryGrpcService.this.store.restock(this.lines);
                    RestockSummary.Builder summary = RestockSummary.newBuilder()
                        .setLineCount(this.lines.size())
                        .setTotalUnits(this.lines.stream().mapToInt(Line::quantity).sum());
                    levels.forEach((sku, qty) -> summary.addFinalLevels(stockLevel(sku, qty)));
                    responseObserver.onNext(summary.build());
                    responseObserver.onCompleted();
                }
                catch (InventoryException ex) {
                    responseObserver.onError(toStatus(ex));
                }
            }
        };
    }

    private static StockLevel stockLevel(String sku, int quantity) {
        return StockLevel.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    private static StatusRuntimeException toStatus(InventoryException ex) {
        Status status = switch (ex.getReason()) {
            case INVALID_REQUEST -> Status.INVALID_ARGUMENT;
            case INSUFFICIENT_STOCK -> Status.FAILED_PRECONDITION;
            case RESERVATION_CANCELLED -> Status.ABORTED;
        };
        return status.withDescription(ex.getMessage()).asRuntimeException();
    }
}
