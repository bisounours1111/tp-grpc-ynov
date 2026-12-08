package com.ynov.shop.inventory.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.ynov.shop.inventory.service.InventoryException.Reason;
import org.springframework.stereotype.Component;

/**
 * Stock en mémoire. Toutes les mutations passent par {@link ConcurrentHashMap#compute}, atomique par
 * référence : deux réservations simultanées ne peuvent pas produire un stock négatif.
 */
@Component
public class StockStore {

    public record Reservation(String id, String sku, int quantity, int remaining) {
    }

    public record Line(String sku, int quantity) {
    }

    private final ConcurrentHashMap<String, Integer> stock = new ConcurrentHashMap<>();

    private final ConcurrentHashMap<String, Reservation> reservations = new ConcurrentHashMap<>();

    public StockStore() {
        this.stock.put("BOOK-001", 10);
        this.stock.put("BOOK-002", 3);
        this.stock.put("ELEC-001", 5);
        this.stock.put("ELEC-002", 0);
        this.stock.put("CLOT-001", 20);
    }

    public int quantity(String sku) {
        return this.stock.getOrDefault(sku, 0);
    }

    public Reservation reserve(String sku, int quantity) {
        validate(sku, quantity);
        int[] remaining = new int[1];
        // compute est atomique pour une clé : vérification + décrément sans fenêtre de concurrence.
        this.stock.compute(sku, (key, current) -> {
            int available = (current != null) ? current : 0;
            if (available < quantity) {
                throw new InventoryException(Reason.INSUFFICIENT_STOCK, "Stock insuffisant pour " + sku
                        + " : demandé " + quantity + ", disponible " + available);
            }
            remaining[0] = available - quantity;
            return remaining[0];
        });
        Reservation reservation = new Reservation(UUID.randomUUID().toString(), sku, quantity, remaining[0]);
        this.reservations.put(reservation.id(), reservation);
        return reservation;
    }

    public int release(String reservationId) {
        Reservation reservation = this.reservations.remove(reservationId);
        if (reservation == null) {
            throw new InventoryException(Reason.RESERVATION_NOT_FOUND, "Réservation inconnue : " + reservationId);
        }
        return this.stock.merge(reservation.sku(), reservation.quantity(), Integer::sum);
    }

    /** Applique un réapprovisionnement complet ; renvoie le niveau final par référence (ordre d'apparition). */
    public Map<String, Integer> restock(List<Line> lines) {
        lines.forEach((line) -> validate(line.sku(), line.quantity()));
        Map<String, Integer> finalLevels = new LinkedHashMap<>();
        for (Line line : lines) {
            finalLevels.put(line.sku(), this.stock.merge(line.sku(), line.quantity(), Integer::sum));
        }
        return finalLevels;
    }

    private static void validate(String sku, int quantity) {
        if (sku == null || sku.isBlank()) {
            throw new InventoryException(Reason.INVALID_REQUEST, "La référence (sku) est obligatoire");
        }
        if (quantity <= 0) {
            throw new InventoryException(Reason.INVALID_REQUEST,
                    "La quantité doit être strictement positive (reçu " + quantity + " pour " + sku + ")");
        }
    }
}
