package com.ynov.shop.order.client;

import com.ynov.shop.catalog.v1.CatalogServiceGrpc.CatalogServiceBlockingStub;
import com.ynov.shop.catalog.v1.GetProductRequest;
import com.ynov.shop.catalog.v1.Product;
import org.springframework.stereotype.Component;

@Component
public class CatalogClient {

    public static final String SOURCE = "catalog-service";

    private final RemoteCaller<CatalogServiceBlockingStub> caller;

    public CatalogClient(RemoteCaller<CatalogServiceBlockingStub> caller) {
        this.caller = caller;
    }

    public Product getProduct(String sku) {
        return this.caller.call((stub) -> stub.getProduct(GetProductRequest.newBuilder().setSku(sku).build()));
    }
}
