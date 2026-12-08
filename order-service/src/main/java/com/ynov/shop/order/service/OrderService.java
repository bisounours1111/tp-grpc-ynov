package com.ynov.shop.order.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.google.protobuf.Timestamp;
import com.ynov.shop.catalog.v1.Product;
import com.ynov.shop.common.v1.ItemLine;
import com.ynov.shop.common.v1.Money;
import com.ynov.shop.inventory.v1.ReserveResponse;
import com.ynov.shop.order.client.CatalogClient;
import com.ynov.shop.order.client.InventoryClient;
import com.ynov.shop.order.client.RemoteServiceException;
import com.ynov.shop.order.v1.CreateOrderRequest;
import com.ynov.shop.order.v1.Order;
import com.ynov.shop.order.v1.OrderLine;
import com.ynov.shop.order.v1.OrderStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Orchestration d'une commande :
 * <ol>
 * <li>validation de la demande ;</li>
 * <li>vérification de <b>toutes</b> les lignes auprès du catalogue (aucune réservation tant qu'une ligne est
 * inconnue) ;</li>
 * <li>réservation ligne à ligne, chacune sous une clé générée ici ({@code <orderId>:<n° de ligne>}) ; au premier
 * échec, toutes les clés tentées sont annulées (compensation), <b>y compris celle de la ligne en échec</b> : si
 * l'échec est un timeout, inventory a pu réserver sans que la réponse arrive. L'annulation est idempotente côté
 * inventory, et une réservation qui arriverait après son annulation est refusée.</li>
 * </ol>
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final CatalogClient catalog;

    private final InventoryClient inventory;

    private final Clock clock;

    private final Map<String, Order> orders = new ConcurrentHashMap<>();

    public OrderService(CatalogClient catalog, InventoryClient inventory) {
        this.catalog = catalog;
        this.inventory = inventory;
        this.clock = Clock.systemUTC();
    }

    public Order create(CreateOrderRequest request) {
        validate(request);

        List<Product> products = new ArrayList<>();
        for (ItemLine line : request.getLinesList()) {
            products.add(this.catalog.getProduct(line.getSku().trim()));
        }

        String orderId = UUID.randomUUID().toString();
        List<String> attemptedKeys = new ArrayList<>();
        List<ReserveResponse> reservations = new ArrayList<>();
        try {
            for (int i = 0; i < request.getLinesCount(); i++) {
                ItemLine line = request.getLines(i);
                String key = orderId + ":" + (i + 1);
                attemptedKeys.add(key); // ajoutée AVANT l'appel : annulable même sans réponse
                reservations.add(this.inventory.reserve(key, line.getSku().trim(), line.getQuantity()));
            }
        }
        catch (RuntimeException ex) {
            rollback(attemptedKeys);
            throw ex;
        }

        Order.Builder order = Order.newBuilder()
            .setOrderId(orderId)
            .setCustomerId(request.getCustomerId().trim())
            .setStatus(OrderStatus.ORDER_STATUS_CONFIRMED)
            .setCreatedAt(now());
        long totalCents = 0;
        String currency = "EUR";
        for (int i = 0; i < request.getLinesCount(); i++) {
            ItemLine line = request.getLines(i);
            Product product = products.get(i);
            Money unitPrice = product.getPrice();
            currency = unitPrice.getCurrency();
            long lineTotal = Math.multiplyExact(unitPrice.getAmountCents(), (long) line.getQuantity());
            totalCents = Math.addExact(totalCents, lineTotal);
            order.addLines(OrderLine.newBuilder()
                .setSku(product.getSku())
                .setProductName(product.getName())
                .setQuantity(line.getQuantity())
                .setUnitPrice(unitPrice)
                .setLineTotal(money(lineTotal, currency))
                .setReservationId(reservations.get(i).getReservationId()));
        }
        order.setTotal(money(totalCents, currency));
        Order created = order.build();
        this.orders.put(created.getOrderId(), created);
        return created;
    }

    public Order get(String orderId) {
        Order order = this.orders.get(orderId.trim());
        if (order == null) {
            throw new OrderNotFoundException(orderId);
        }
        return order;
    }

    private void rollback(List<String> reservationKeys) {
        for (String key : reservationKeys) {
            try {
                this.inventory.release(key);
            }
            catch (RemoteServiceException ex) {
                // Limite connue : sans file de reprise, cette réservation reste à annuler manuellement.
                log.error("Échec de l'annulation de la réservation {} : {}", key, ex.getMessage());
            }
        }
    }

    private static void validate(CreateOrderRequest request) {
        if (request.getCustomerId().isBlank()) {
            throw new InvalidOrderException("Le client (customer_id) est obligatoire");
        }
        if (request.getLinesCount() == 0) {
            throw new InvalidOrderException("La commande doit contenir au moins une ligne");
        }
        for (int i = 0; i < request.getLinesCount(); i++) {
            ItemLine line = request.getLines(i);
            if (line.getSku().isBlank()) {
                throw new InvalidOrderException("Ligne " + (i + 1) + " : la référence (sku) est obligatoire");
            }
            if (line.getQuantity() <= 0) {
                throw new InvalidOrderException("Ligne " + (i + 1) + " : la quantité doit être strictement positive");
            }
        }
    }

    private Timestamp now() {
        Instant now = this.clock.instant();
        return Timestamp.newBuilder().setSeconds(now.getEpochSecond()).setNanos(now.getNano()).build();
    }

    private static Money money(long cents, String currency) {
        return Money.newBuilder().setAmountCents(cents).setCurrency(currency).build();
    }
}
