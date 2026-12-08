package com.ynov.shop.inventory.service;

/** Erreur métier de l'inventaire, traduite en statut gRPC par la couche d'exposition. */
public class InventoryException extends RuntimeException {

    public enum Reason {
        INVALID_REQUEST, INSUFFICIENT_STOCK, RESERVATION_NOT_FOUND
    }

    private final Reason reason;

    public InventoryException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason getReason() {
        return this.reason;
    }
}
