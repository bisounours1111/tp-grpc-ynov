package com.ynov.shop.order.client;

import java.util.concurrent.TimeUnit;

import com.ynov.shop.catalog.v1.CatalogServiceGrpc.CatalogServiceBlockingStub;
import com.ynov.shop.catalog.v1.GetProductRequest;
import com.ynov.shop.catalog.v1.Product;
import io.grpc.StatusRuntimeException;
import org.springframework.stereotype.Component;

@Component
public class CatalogClient {

    public static final String SOURCE = "catalog-service";

    private final CatalogServiceBlockingStub stub;

    private final ClientsProperties properties;

    public CatalogClient(CatalogServiceBlockingStub stub, ClientsProperties properties) {
        this.stub = stub;
        this.properties = properties;
    }

    public Product getProduct(String sku) {
        try {
            return this.stub.withDeadlineAfter(this.properties.timeout().toMillis(), TimeUnit.MILLISECONDS)
                .getProduct(GetProductRequest.newBuilder().setSku(sku).build());
        }
        catch (StatusRuntimeException ex) {
            throw new RemoteServiceException(SOURCE, ex.getStatus());
        }
    }
}
