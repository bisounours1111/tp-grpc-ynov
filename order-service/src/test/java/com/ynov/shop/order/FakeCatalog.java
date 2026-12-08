package com.ynov.shop.order;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.ynov.shop.catalog.v1.CatalogServiceGrpc;
import com.ynov.shop.catalog.v1.Category;
import com.ynov.shop.catalog.v1.GetProductRequest;
import com.ynov.shop.catalog.v1.Product;
import com.ynov.shop.common.v1.Money;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

/** Double de test du catalogue, servi in-process. Peut simuler une panne ou une lenteur. */
class FakeCatalog extends CatalogServiceGrpc.CatalogServiceImplBase {

    private static final Map<String, Product> PRODUCTS = Map.of("BOOK-001",
            product("BOOK-001", "Clean Architecture", 3290), "BOOK-002",
            product("BOOK-002", "Designing Data-Intensive Applications", 4590), "ELEC-001",
            product("ELEC-001", "Clavier mécanique", 8990));

    volatile boolean down;

    volatile Duration delay = Duration.ZERO;

    /** Nombre d'appels qui échouent en UNAVAILABLE avant que le service ne réponde normalement. */
    final AtomicInteger failuresBeforeRecovery = new AtomicInteger();

    void reset() {
        this.down = false;
        this.failuresBeforeRecovery.set(0);
        this.delay = Duration.ZERO;
    }

    @Override
    public void getProduct(GetProductRequest request, StreamObserver<Product> responseObserver) {
        if (this.down || this.failuresBeforeRecovery.getAndUpdate((n) -> Math.max(0, n - 1)) > 0) {
            responseObserver.onError(Status.UNAVAILABLE.withDescription("catalogue arrêté").asRuntimeException());
            return;
        }
        try {
            Thread.sleep(this.delay);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        Product product = PRODUCTS.get(request.getSku());
        if (product == null) {
            responseObserver.onError(
                    Status.NOT_FOUND.withDescription("Produit inconnu : " + request.getSku()).asRuntimeException());
            return;
        }
        responseObserver.onNext(product);
        responseObserver.onCompleted();
    }

    private static Product product(String sku, String name, long cents) {
        return Product.newBuilder()
            .setSku(sku)
            .setName(name)
            .setCategory(Category.CATEGORY_BOOK)
            .setPrice(Money.newBuilder().setAmountCents(cents).setCurrency("EUR"))
            .build();
    }
}
