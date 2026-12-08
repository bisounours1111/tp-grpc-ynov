package com.ynov.shop.inventory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.ynov.shop.common.v1.ItemLine;
import com.ynov.shop.inventory.v1.GetStockRequest;
import com.ynov.shop.inventory.v1.InventoryServiceGrpc;
import com.ynov.shop.inventory.v1.InventoryServiceGrpc.InventoryServiceBlockingStub;
import com.ynov.shop.inventory.v1.InventoryServiceGrpc.InventoryServiceStub;
import com.ynov.shop.inventory.v1.ReleaseReservationRequest;
import com.ynov.shop.inventory.v1.ReleaseReservationResponse;
import com.ynov.shop.inventory.v1.ReserveRequest;
import com.ynov.shop.inventory.v1.ReserveResponse;
import com.ynov.shop.inventory.v1.RestockSummary;
import com.ynov.shop.inventory.v1.StockLevel;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.test.annotation.DirtiesContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/** Tests d'intégration : serveur gRPC in-process, aucun port réseau ouvert. Contexte neuf par test (stock initial). */
@SpringBootTest
@AutoConfigureTestGrpcTransport
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class InventoryServiceIT {

    @Autowired
    private GrpcChannelFactory channels;

    private InventoryServiceBlockingStub stub;

    private InventoryServiceStub asyncStub;

    @BeforeEach
    void setUp() {
        ManagedChannel channel = this.channels.createChannel("inventory");
        this.stub = InventoryServiceGrpc.newBlockingStub(channel);
        this.asyncStub = InventoryServiceGrpc.newStub(channel);
    }

    @Test
    void getStockReturnsInitialQuantity() {
        assertThat(stock("BOOK-002")).isEqualTo(3);
        assertThat(stock("ELEC-002")).isZero();
    }

    @Test
    void getStockUnknownSkuIsZero() {
        assertThat(stock("UNKNOWN-999")).isZero();
        assertThat(stock("")).isZero();
    }

    @Test
    void reserveDecrementsStockAndReturnsReservation() {
        ReserveResponse response = reserve("BOOK-001", 2);
        assertThat(response.getReservationId()).isNotBlank();
        assertThat(response.getRemainingQuantity()).isEqualTo(8);
        assertThat(stock("BOOK-001")).isEqualTo(8);
    }

    @Test
    void reserveWithInsufficientStockIsFailedPrecondition() {
        assertStatus(() -> reserve("BOOK-002", 5), Status.Code.FAILED_PRECONDITION);
        assertStatus(() -> reserve("UNKNOWN-999", 1), Status.Code.FAILED_PRECONDITION);
        assertThat(stock("BOOK-002")).isEqualTo(3);
    }

    @Test
    void reserveIncoherentRequestIsInvalidArgument() {
        assertStatus(() -> reserve("BOOK-001", 0), Status.Code.INVALID_ARGUMENT);
        assertStatus(() -> reserve("BOOK-001", -3), Status.Code.INVALID_ARGUMENT);
        assertStatus(() -> reserve("", 1), Status.Code.INVALID_ARGUMENT);
        assertThat(stock("BOOK-001")).isEqualTo(10);
    }

    @Test
    void releaseRestoresStockAndIsIdempotent() {
        ReserveResponse reservation = reserve("ELEC-001", 3);
        assertThat(stock("ELEC-001")).isEqualTo(2);
        ReleaseReservationResponse first = release(reservation.getReservationId());
        assertThat(first.getReleased()).isTrue();
        assertThat(first.getStock().getQuantity()).isEqualTo(5);
        assertThat(release(reservation.getReservationId()).getReleased()).isFalse();
        assertThat(stock("ELEC-001")).isEqualTo(5);
    }

    @Test
    void reserveWithSameKeyIsIdempotent() {
        ReserveResponse first = reserve("order-1:1", "BOOK-001", 2);
        ReserveResponse replay = reserve("order-1:1", "BOOK-001", 2);
        assertThat(first.getReservationId()).isEqualTo("order-1:1");
        assertThat(replay).isEqualTo(first);
        assertThat(stock("BOOK-001")).isEqualTo(8);
    }

    @Test
    void reserveWithSameKeyButDifferentContentIsInvalidArgument() {
        reserve("order-2:1", "BOOK-001", 2);
        assertStatus(() -> reserve("order-2:1", "BOOK-001", 3), Status.Code.INVALID_ARGUMENT);
        assertThat(stock("BOOK-001")).isEqualTo(8);
    }

    @Test
    void reservationArrivingAfterItsCancellationIsRejected() {
        // Cas du timeout : l'appelant annule une clé dont la réservation n'est pas (encore) arrivée.
        assertThat(release("order-3:1").getReleased()).isFalse();
        assertStatus(() -> reserve("order-3:1", "BOOK-001", 1), Status.Code.ABORTED);
        assertThat(stock("BOOK-001")).isEqualTo(10);
    }

    @Test
    void concurrentReservationsNeverProduceNegativeStock() throws Exception {
        // CLOT-001 = 20 ; 50 réservations unitaires simultanées => exactement 20 succès.
        int attempts = 50;
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    reserve("CLOT-001", 1);
                    ok.incrementAndGet();
                }
                catch (StatusRuntimeException ex) {
                    assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
                    rejected.incrementAndGet();
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(10, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertThat(ok).hasValue(20);
        assertThat(rejected).hasValue(30);
        assertThat(stock("CLOT-001")).isZero();
    }

    @Test
    void restockStreamReturnsSummary() throws Exception {
        RestockSummary summary = restock(line("ELEC-002", 5), line("ELEC-002", 3), line("NEW-001", 7));
        assertThat(summary.getLineCount()).isEqualTo(3);
        assertThat(summary.getTotalUnits()).isEqualTo(15);
        assertThat(summary.getFinalLevelsList()).extracting(StockLevel::getSku, StockLevel::getQuantity)
            .containsExactly(org.assertj.core.groups.Tuple.tuple("ELEC-002", 8),
                    org.assertj.core.groups.Tuple.tuple("NEW-001", 7));
        assertThat(stock("NEW-001")).isEqualTo(7);
    }

    @Test
    void restockWithInvalidLineIsRejectedAndNothingApplied() {
        assertThatExceptionOfType(StatusRuntimeException.class)
            .isThrownBy(() -> restock(line("ELEC-002", 5), line("ELEC-002", -1)))
            .satisfies((ex) -> assertThat(ex.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
        assertThat(stock("ELEC-002")).isZero();
    }

    @Test
    void restockBeyondInt32CapacityIsRejectedAndNothingApplied() {
        assertStatus(() -> {
            try {
                restock(line("BOOK-001", Integer.MAX_VALUE));
            }
            catch (StatusRuntimeException ex) {
                throw ex;
            }
            catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        }, Status.Code.INVALID_ARGUMENT);
        assertThat(stock("BOOK-001")).isEqualTo(10);
    }

    private RestockSummary restock(ItemLine... lines) throws Exception {
        java.util.concurrent.CompletableFuture<RestockSummary> result = new java.util.concurrent.CompletableFuture<>();
        StreamObserver<ItemLine> requests = this.asyncStub.restock(new StreamObserver<>() {
            @Override
            public void onNext(RestockSummary value) {
                result.complete(value);
            }

            @Override
            public void onError(Throwable t) {
                result.completeExceptionally(t);
            }

            @Override
            public void onCompleted() {
            }
        });
        for (ItemLine line : lines) {
            requests.onNext(line);
        }
        requests.onCompleted();
        try {
            return result.get(5, TimeUnit.SECONDS);
        }
        catch (java.util.concurrent.ExecutionException ex) {
            throw (StatusRuntimeException) ex.getCause();
        }
    }

    private static ItemLine line(String sku, int quantity) {
        return ItemLine.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    private ReserveResponse reserve(String sku, int quantity) {
        return this.stub.reserve(ReserveRequest.newBuilder().setSku(sku).setQuantity(quantity).build());
    }

    private ReserveResponse reserve(String key, String sku, int quantity) {
        return this.stub.reserve(
                ReserveRequest.newBuilder().setReservationId(key).setSku(sku).setQuantity(quantity).build());
    }

    private ReleaseReservationResponse release(String key) {
        return this.stub.releaseReservation(ReleaseReservationRequest.newBuilder().setReservationId(key).build());
    }

    private int stock(String sku) {
        return this.stub.getStock(GetStockRequest.newBuilder().setSku(sku).build()).getQuantity();
    }

    private static void assertStatus(Runnable call, Status.Code expected) {
        assertThatExceptionOfType(StatusRuntimeException.class).isThrownBy(call::run)
            .satisfies((ex) -> assertThat(ex.getStatus().getCode()).isEqualTo(expected));
    }
}
