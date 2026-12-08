package com.ynov.shop.inventory.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.ynov.shop.inventory.service.InventoryException.Reason;
import org.springframework.stereotype.Component;

/**
 * Stock en mémoire. Toutes les mutations passent par {@link ConcurrentHashMap#compute}, atomique par
 * référence : deux réservations simultanées ne peuvent pas produire un stock négatif.
 * <p>
 * Les réservations sont idempotentes sur leur clé ({@code reservationId}, choisie par l'appelant) : réserver et
 * annuler une même clé passent par {@code reservations.compute(clé)}, donc sont sérialisés. Une annulation laisse
 * une trace ({@code cancelled}) : une réservation qui arrive après son annulation (requête retardée par le réseau)
 * est refusée au lieu de décrémenter le stock.
 */
@Component
public class StockStore {

    public record Reservation(String id, String sku, int quantity, int remaining) {
    }

    public record Release(boolean released, String sku, int level) {
    }

    public record Line(String sku, int quantity) {
    }

    private final ConcurrentHashMap<String, Integer> stock = new ConcurrentHashMap<>();

    private final ConcurrentHashMap<String, Reservation> reservations = new ConcurrentHashMap<>();

    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();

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

    /**
     * Réserve {@code quantity} unités de {@code sku} sous la clé {@code reservationId} (générée si vide). Rejouer
     * une clé existante renvoie la réservation d'origine sans toucher au stock.
     */
    public Reservation reserve(String reservationId, String sku, int quantity) {
        validate(sku, quantity);
        String key = (reservationId == null || reservationId.isBlank()) ? UUID.randomUUID().toString()
                : reservationId.trim();
        return this.reservations.compute(key, (k, existing) -> {
            if (existing != null) {
                if (!existing.sku().equals(sku) || existing.quantity() != quantity) {
                    throw new InventoryException(Reason.INVALID_REQUEST,
                            "La clé " + k + " est déjà utilisée pour une autre réservation");
                }
                return existing; // rejeu : idempotent
            }
            if (this.cancelled.contains(k)) {
                throw new InventoryException(Reason.RESERVATION_CANCELLED, "La réservation " + k + " a été annulée");
            }
            return new Reservation(k, sku, quantity, decrement(sku, quantity));
        });
    }

    /**
     * Annule la réservation {@code reservationId} et restitue le stock. Idempotent : une clé inconnue (réservation
     * jamais arrivée, ou déjà annulée) renvoie {@code released = false} et la clé est marquée annulée.
     */
    public Release release(String reservationId) {
        if (reservationId == null || reservationId.isBlank()) {
            throw new InventoryException(Reason.INVALID_REQUEST, "La clé de réservation est obligatoire");
        }
        Release[] result = new Release[1];
        this.reservations.compute(reservationId.trim(), (k, existing) -> {
            this.cancelled.add(k);
            if (existing == null) {
                result[0] = new Release(false, "", 0);
            }
            else {
                result[0] = new Release(true, existing.sku(),
                        this.stock.merge(existing.sku(), existing.quantity(), Integer::sum));
            }
            return null;
        });
        return result[0];
    }

    private int decrement(String sku, int quantity) {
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
        return remaining[0];
    }

    /** Applique un réapprovisionnement complet ; renvoie le niveau final par référence (ordre d'apparition). */
    public Map<String, Integer> restock(List<Line> lines) {
        lines.forEach((line) -> validate(line.sku(), line.quantity()));
        // Refus des volumes qui dépasseraient la capacité d'un int32 (sinon débordement => stock négatif).
        Map<String, Long> projected = new LinkedHashMap<>();
        long totalUnits = 0;
        for (Line line : lines) {
            totalUnits += line.quantity();
            projected.merge(line.sku(), (long) line.quantity(), Long::sum);
        }
        if (totalUnits > Integer.MAX_VALUE) {
            throw new InventoryException(Reason.INVALID_REQUEST, "Volume total du réapprovisionnement trop élevé");
        }
        projected.forEach((sku, added) -> {
            if (quantity(sku) + added > Integer.MAX_VALUE) {
                throw new InventoryException(Reason.INVALID_REQUEST, "Stock maximal dépassé pour " + sku);
            }
        });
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
