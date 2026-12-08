package com.ynov.shop.order.service;

public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(String orderId) {
        super("Commande inconnue : " + orderId);
    }
}
