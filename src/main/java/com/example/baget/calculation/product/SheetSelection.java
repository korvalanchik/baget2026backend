package com.example.baget.calculation.product;

import jakarta.validation.constraints.*;

/** A selected sheet material, its layer count and (optionally) its supplier. */
public record SheetSelection(
        @NotNull @Positive Long partNo,
        @NotNull @Min(1) @Max(10000) Integer quantityPerProduct,
        MaterialSource materialSource
) {
    /** Legacy payloads and Java callers continue to mean workshop stock. */
    public SheetSelection(Long partNo, Integer quantityPerProduct) {
        this(partNo, quantityPerProduct, MaterialSource.STOCK);
    }

    public boolean customerSupplied() {
        return MaterialSource.effective(materialSource) == MaterialSource.CUSTOMER;
    }
}
