package com.ynov.shop.order.client;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paramètres des appels sortants. Les adresses sont portées par les canaux Spring gRPC
 * ({@code spring.grpc.client.channel.<nom>.target}).
 *
 * @param timeout délai maximal d'un appel vers un autre service (2 s par défaut)
 */
@ConfigurationProperties("shop.clients")
public record ClientsProperties(Duration timeout) {

    public ClientsProperties {
        if (timeout == null) {
            timeout = Duration.ofSeconds(2);
        }
    }
}
