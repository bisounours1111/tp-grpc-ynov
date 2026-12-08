package com.ynov.shop.catalog.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.ynov.shop.catalog.v1.Category;
import com.ynov.shop.catalog.v1.Product;
import com.ynov.shop.common.v1.Money;
import org.springframework.stereotype.Repository;

/** Référentiel produits en mémoire (lecture seule), initialisé avec les données de l'énoncé. */
@Repository
public class ProductRepository {

    private final Map<String, Product> products = new LinkedHashMap<>();

    public ProductRepository() {
        add("BOOK-001", "Clean Architecture", "A Craftsman's Guide to Software Structure and Design",
                Category.CATEGORY_BOOK, 3290);
        add("BOOK-002", "Designing Data-Intensive Applications",
                "The Big Ideas Behind Reliable, Scalable, and Maintainable Systems", Category.CATEGORY_BOOK, 4590);
        add("ELEC-001", "Clavier mécanique", "Clavier mécanique switches rouges, layout AZERTY",
                Category.CATEGORY_ELECTRONICS, 8990);
        add("ELEC-002", "Souris sans fil", "Souris sans fil ergonomique 2,4 GHz", Category.CATEGORY_ELECTRONICS, 2990);
        add("CLOT-001", "Sweat gRPC", "Sweat à capuche brodé du logo gRPC", Category.CATEGORY_CLOTHING, 3900);
    }

    private void add(String sku, String name, String description, Category category, long priceCents) {
        this.products.put(sku, Product.newBuilder()
            .setSku(sku)
            .setName(name)
            .setDescription(description)
            .setCategory(category)
            .setPrice(Money.newBuilder().setAmountCents(priceCents).setCurrency("EUR"))
            .build());
    }

    public Optional<Product> findBySku(String sku) {
        return Optional.ofNullable(this.products.get(sku));
    }

    public List<Product> findAll(Category category) {
        return this.products.values()
            .stream()
            .filter((p) -> category == Category.CATEGORY_UNSPECIFIED || p.getCategory() == category)
            .toList();
    }
}
