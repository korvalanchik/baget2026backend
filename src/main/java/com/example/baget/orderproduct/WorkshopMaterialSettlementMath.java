package com.example.baget.orderproduct;

import java.math.BigDecimal;
import java.util.Objects;

/** Pure validation for material accounting when a product is stopped. */
public final class WorkshopMaterialSettlementMath {
    private WorkshopMaterialSettlementMath() {}

    public static void validate(BigDecimal taken, BigDecimal used, BigDecimal returned, BigDecimal scrapped) {
        Objects.requireNonNull(taken, "taken");
        Objects.requireNonNull(used, "used");
        Objects.requireNonNull(returned, "returned");
        Objects.requireNonNull(scrapped, "scrapped");
        if (taken.signum() < 0 || used.signum() < 0 || returned.signum() < 0 || scrapped.signum() < 0)
            throw new IllegalArgumentException("Material quantities cannot be negative");
        if (taken.compareTo(used.add(returned).add(scrapped)) != 0)
            throw new IllegalArgumentException("Taken quantity must equal used + returned + scrapped");
    }

    public static BigDecimal stockDebit(BigDecimal used, BigDecimal scrapped) {
        Objects.requireNonNull(used, "used");
        Objects.requireNonNull(scrapped, "scrapped");
        if (used.signum() < 0 || scrapped.signum() < 0)
            throw new IllegalArgumentException("Material quantities cannot be negative");
        return used.add(scrapped);
    }
}
