package com.ynov.shop.catalog.grpc;

import com.ynov.shop.catalog.service.ProductRepository;
import com.ynov.shop.catalog.v1.CatalogServiceGrpc;
import com.ynov.shop.catalog.v1.Category;
import com.ynov.shop.catalog.v1.GetProductRequest;
import com.ynov.shop.catalog.v1.ListProductsRequest;
import com.ynov.shop.catalog.v1.Product;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;

@GrpcService
public class CatalogGrpcService extends CatalogServiceGrpc.CatalogServiceImplBase {

    private final ProductRepository repository;

    public CatalogGrpcService(ProductRepository repository) {
        this.repository = repository;
    }

    @Override
    public void getProduct(GetProductRequest request, StreamObserver<Product> responseObserver) {
        String sku = request.getSku().trim();
        if (sku.isEmpty()) {
            responseObserver.onError(
                    Status.INVALID_ARGUMENT.withDescription("La référence (sku) est obligatoire").asRuntimeException());
            return;
        }
        this.repository.findBySku(sku).ifPresentOrElse((product) -> {
            responseObserver.onNext(product);
            responseObserver.onCompleted();
        }, () -> responseObserver
            .onError(Status.NOT_FOUND.withDescription("Produit inconnu : " + sku).asRuntimeException()));
    }

    @Override
    public void listProducts(ListProductsRequest request, StreamObserver<Product> responseObserver) {
        if (request.getCategory() == Category.UNRECOGNIZED) {
            responseObserver.onError(Status.INVALID_ARGUMENT.withDescription("Catégorie inconnue").asRuntimeException());
            return;
        }
        for (Product product : this.repository.findAll(request.getCategory())) {
            responseObserver.onNext(product);
        }
        responseObserver.onCompleted();
    }
}
