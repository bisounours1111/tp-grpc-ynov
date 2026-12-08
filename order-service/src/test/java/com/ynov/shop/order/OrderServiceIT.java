package com.ynov.shop.order;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.ynov.shop.common.v1.ItemLine;
import com.ynov.shop.order.v1.CreateOrderRequest;
import com.ynov.shop.order.v1.CreateOrderResult;
import com.ynov.shop.order.v1.GetOrderRequest;
import com.ynov.shop.order.v1.Order;
import com.ynov.shop.order.v1.OrderLine;
import com.ynov.shop.order.v1.OrderServiceGrpc;
import com.ynov.shop.order.v1.OrderServiceGrpc.OrderServiceBlockingStub;
import com.ynov.shop.order.v1.OrderServiceGrpc.OrderServiceStub;
import com.ynov.shop.order.v1.OrderStatus;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.grpc.client.GrpcChannelFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * Tests d'intégration de order-service sans démarrer catalog ni inventory : des doubles de ces services sont
 * exposés sur le serveur gRPC in-process, vers lequel le transport de test redirige aussi les canaux clients.
 * Aucun port réseau n'est ouvert.
 */
@SpringBootTest(properties = "shop.clients.timeout=500ms")
@AutoConfigureTestGrpcTransport
class OrderServiceIT {

    private static final Metadata.Key<String> SOURCE = Metadata.Key.of("x-error-source",
            Metadata.ASCII_STRING_MARSHALLER);

    @TestConfiguration
    static class Fakes {

        @Bean
        FakeCatalog fakeCatalog() {
            return new FakeCatalog();
        }

        @Bean
        FakeInventory fakeInventory() {
            return new FakeInventory();
        }

    }

    @Autowired
    private GrpcChannelFactory channels;

    @Autowired
    private FakeCatalog catalog;

    @Autowired
    private FakeInventory inventory;

    private OrderServiceBlockingStub stub;

    private OrderServiceStub asyncStub;

    @BeforeEach
    void setUp() {
        this.catalog.reset();
        this.inventory.reset();
        ManagedChannel channel = this.channels.createChannel("order");
        this.stub = OrderServiceGrpc.newBlockingStub(channel);
        this.asyncStub = OrderServiceGrpc.newStub(channel);
    }

    @Test
    void createOrderComputesAmountsAndReservesStock() {
        Order order = this.stub.createOrder(request("alice", line("BOOK-001", 2), line("ELEC-001", 1)));

        assertThat(order.getOrderId()).isNotBlank();
        assertThat(order.getCustomerId()).isEqualTo("alice");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.ORDER_STATUS_CONFIRMED);
        assertThat(order.getCreatedAt().getSeconds()).isPositive();
        assertThat(order.getTotal().getAmountCents()).isEqualTo(15570);
        assertThat(order.getTotal().getCurrency()).isEqualTo("EUR");
        assertThat(order.getLinesList()).hasSize(2);
        OrderLine first = order.getLines(0);
        assertThat(first.getProductName()).isEqualTo("Clean Architecture");
        assertThat(first.getUnitPrice().getAmountCents()).isEqualTo(3290);
        assertThat(first.getLineTotal().getAmountCents()).isEqualTo(6580);
        assertThat(first.getReservationId()).isNotBlank();
        assertThat(order.getLines(1).getLineTotal().getAmountCents()).isEqualTo(8990);
        assertThat(this.inventory.stock).containsEntry("BOOK-001", 8).containsEntry("ELEC-001", 4);
    }

    @Test
    void getOrderReturnsTheSameOrder() {
        Order created = this.stub.createOrder(request("bob", line("BOOK-002", 1)));
        Order read = this.stub.getOrder(GetOrderRequest.newBuilder().setOrderId(created.getOrderId()).build());
        assertThat(read).isEqualTo(created);
    }

    @Test
    void getUnknownOrderIsNotFound() {
        StatusRuntimeException ex = assertStatus(
                () -> this.stub.getOrder(GetOrderRequest.newBuilder().setOrderId("nope").build()),
                Status.Code.NOT_FOUND);
        assertThat(ex.getTrailers().get(SOURCE)).isEqualTo("order-service");
    }

    @Test
    void unknownProductIsNotFoundFromCatalog() {
        StatusRuntimeException ex = assertStatus(() -> this.stub.createOrder(request("carol", line("NOPE-1", 1))),
                Status.Code.NOT_FOUND);
        assertThat(ex.getStatus().getDescription()).startsWith("[catalog-service]");
        assertThat(ex.getTrailers().get(SOURCE)).isEqualTo("catalog-service");
        assertThat(this.inventory.stock).containsEntry("BOOK-001", 10);
    }

    @Test
    void orderThatCannotBeFullyServedReservesNothing() {
        StatusRuntimeException ex = assertStatus(
                () -> this.stub.createOrder(request("dave", line("BOOK-001", 1), line("BOOK-002", 5))),
                Status.Code.FAILED_PRECONDITION);
        assertThat(ex.getTrailers().get(SOURCE)).isEqualTo("inventory-service");
        assertThat(this.inventory.stock).containsEntry("BOOK-001", 10).containsEntry("BOOK-002", 3);
    }

    @Test
    void orderWithoutLinesIsInvalidArgument() {
        assertStatus(() -> this.stub.createOrder(request("erin")), Status.Code.INVALID_ARGUMENT);
        assertStatus(() -> this.stub.createOrder(request("erin", line("BOOK-001", 0))), Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void customerIsOptional() {
        Order order = this.stub.createOrder(request("", line("BOOK-001", 1)));
        assertThat(order.getOrderId()).isNotBlank();
    }

    @Test
    void catalogUnavailableIsPropagated() {
        this.catalog.down = true;
        StatusRuntimeException ex = assertStatus(() -> this.stub.createOrder(request("frank", line("BOOK-001", 1))),
                Status.Code.UNAVAILABLE);
        assertThat(ex.getTrailers().get(SOURCE)).isEqualTo("catalog-service");
    }

    @Test
    void transientUnavailabilityIsRetriedOnce() {
        // Service qui vient de redémarrer : un UNAVAILABLE ponctuel ne doit pas faire échouer la commande.
        this.catalog.failuresBeforeRecovery.set(1);
        Order order = this.stub.createOrder(request("kim", line("BOOK-001", 1)));
        assertThat(order.getOrderId()).isNotBlank();
    }

    @Test
    void slowCatalogTimesOutWithDeadlineExceeded() {
        this.catalog.delay = Duration.ofSeconds(2);
        long start = System.nanoTime();
        StatusRuntimeException ex = assertStatus(() -> this.stub.createOrder(request("gina", line("BOOK-001", 1))),
                Status.Code.DEADLINE_EXCEEDED);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertThat(elapsedMs).isBetween(400L, 1500L);
        assertThat(ex.getTrailers().get(SOURCE)).isEqualTo("catalog-service");
        assertThat(this.inventory.stock).containsEntry("BOOK-001", 10);
    }

    @Test
    void reservationWhoseResponseTimesOutIsStillCancelled() {
        // Inventory réserve puis répond après la deadline (500 ms) : la commande échoue et rien ne doit rester réservé.
        this.inventory.reserveDelay = Duration.ofSeconds(1);
        StatusRuntimeException ex = assertStatus(
                () -> this.stub.createOrder(request("ivan", line("BOOK-001", 2), line("ELEC-001", 1))),
                Status.Code.DEADLINE_EXCEEDED);
        assertThat(ex.getTrailers().get(SOURCE)).isEqualTo("inventory-service");
        assertThat(this.inventory.stock).containsEntry("BOOK-001", 10).containsEntry("ELEC-001", 5);
    }

    @Test
    void reservationKeysAreDerivedFromTheOrderId() {
        Order order = this.stub.createOrder(request("judy", line("BOOK-001", 1), line("ELEC-001", 1)));
        assertThat(order.getLinesList()).extracting(OrderLine::getReservationId)
            .containsExactly(order.getOrderId() + ":1", order.getOrderId() + ":2");
    }

    @Test
    void batchProducesOneResultPerOrderInOrderAndErrorsDoNotStopTheStream() throws Exception {
        List<CreateOrderResult> results = batch(request("h", line("BOOK-001", 1)), request("h"),
                request("h", line("ELEC-001", 2)));

        assertThat(results).hasSize(3);
        assertThat(results).extracting(CreateOrderResult::getIndex).containsExactly(0, 1, 2);
        assertThat(results.get(0).hasOrder()).isTrue();
        assertThat(results.get(1).hasError()).isTrue();
        assertThat(results.get(1).getError().getCode()).isEqualTo("INVALID_ARGUMENT");
        assertThat(results.get(1).getError().getSource()).isEqualTo("order-service");
        assertThat(results.get(2).hasOrder()).isTrue();
        assertThat(results.get(2).getOrder().getTotal().getAmountCents()).isEqualTo(17980);
    }

    private List<CreateOrderResult> batch(CreateOrderRequest... requests) throws Exception {
        List<CreateOrderResult> results = new ArrayList<>();
        CompletableFuture<Void> done = new CompletableFuture<>();
        StreamObserver<CreateOrderRequest> out = this.asyncStub.createOrders(new StreamObserver<>() {
            @Override
            public void onNext(CreateOrderResult value) {
                results.add(value);
            }

            @Override
            public void onError(Throwable t) {
                done.completeExceptionally(t);
            }

            @Override
            public void onCompleted() {
                done.complete(null);
            }
        });
        for (CreateOrderRequest request : requests) {
            out.onNext(request);
        }
        out.onCompleted();
        done.get(10, TimeUnit.SECONDS);
        return results;
    }

    private static CreateOrderRequest request(String customer, ItemLine... lines) {
        return CreateOrderRequest.newBuilder().setCustomerId(customer).addAllLines(List.of(lines)).build();
    }

    private static ItemLine line(String sku, int quantity) {
        return ItemLine.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    private static StatusRuntimeException assertStatus(Runnable call, Status.Code expected) {
        StatusRuntimeException[] captured = new StatusRuntimeException[1];
        assertThatExceptionOfType(StatusRuntimeException.class).isThrownBy(call::run).satisfies((ex) -> {
            assertThat(ex.getStatus().getCode()).isEqualTo(expected);
            captured[0] = ex;
        });
        return captured[0];
    }
}
