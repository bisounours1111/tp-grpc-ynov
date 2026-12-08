package com.ynov.shop.order.client;

import com.ynov.shop.catalog.v1.CatalogServiceGrpc;
import com.ynov.shop.catalog.v1.CatalogServiceGrpc.CatalogServiceBlockingStub;
import com.ynov.shop.inventory.v1.InventoryServiceGrpc;
import com.ynov.shop.inventory.v1.InventoryServiceGrpc.InventoryServiceBlockingStub;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.GrpcChannelFactory;

/** Appels vers les services distants, à partir des canaux nommés "catalog" et "inventory". */
@Configuration(proxyBeanMethods = false)
public class ClientsConfiguration {

    @Bean
    RemoteCaller<CatalogServiceBlockingStub> catalogCaller(GrpcChannelFactory channels, ClientsProperties properties) {
        return new RemoteCaller<>(CatalogClient.SOURCE, channels.createChannel("catalog"),
                CatalogServiceGrpc::newBlockingStub, properties.timeout());
    }

    @Bean
    RemoteCaller<InventoryServiceBlockingStub> inventoryCaller(GrpcChannelFactory channels,
            ClientsProperties properties) {
        return new RemoteCaller<>(InventoryClient.SOURCE, channels.createChannel("inventory"),
                InventoryServiceGrpc::newBlockingStub, properties.timeout());
    }
}
