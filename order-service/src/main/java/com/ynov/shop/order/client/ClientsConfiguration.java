package com.ynov.shop.order.client;

import com.ynov.shop.catalog.v1.CatalogServiceGrpc;
import com.ynov.shop.catalog.v1.CatalogServiceGrpc.CatalogServiceBlockingStub;
import com.ynov.shop.inventory.v1.InventoryServiceGrpc;
import com.ynov.shop.inventory.v1.InventoryServiceGrpc.InventoryServiceBlockingStub;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.GrpcChannelFactory;

/** Stubs vers les services distants, à partir des canaux nommés "catalog" et "inventory". */
@Configuration(proxyBeanMethods = false)
public class ClientsConfiguration {

    @Bean
    CatalogServiceBlockingStub catalogStub(GrpcChannelFactory channels) {
        return CatalogServiceGrpc.newBlockingStub(channels.createChannel("catalog"));
    }

    @Bean
    InventoryServiceBlockingStub inventoryStub(GrpcChannelFactory channels) {
        return InventoryServiceGrpc.newBlockingStub(channels.createChannel("inventory"));
    }
}
