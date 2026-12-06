package com.example.baget.calculation.product;

/** Origin of a material selected for a customer order. Missing values remain STOCK for legacy requests. */
public enum MaterialSource {
    STOCK,
    CUSTOMER;

    public static MaterialSource effective(MaterialSource source) {
        return source == null ? STOCK : source;
    }
}
