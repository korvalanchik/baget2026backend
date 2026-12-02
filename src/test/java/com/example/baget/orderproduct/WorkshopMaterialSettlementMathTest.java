package com.example.baget.orderproduct;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class WorkshopMaterialSettlementMathTest {
    @Test void quantitiesMustReconcileExactly() {
        assertDoesNotThrow(() -> WorkshopMaterialSettlementMath.validate(
                new BigDecimal("10"), new BigDecimal("3"), new BigDecimal("6"), new BigDecimal("1")));
        assertThrows(IllegalArgumentException.class, () -> WorkshopMaterialSettlementMath.validate(
                new BigDecimal("10"), new BigDecimal("3"), new BigDecimal("5"), new BigDecimal("1")));
    }

    @Test void negativeQuantitiesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> WorkshopMaterialSettlementMath.validate(
                new BigDecimal("1"), new BigDecimal("-1"), new BigDecimal("2"), BigDecimal.ZERO));
    }

    @Test void onlyUsedAndScrappedMaterialReducePhysicalStock() {
        assertEquals(new BigDecimal("4.25"), WorkshopMaterialSettlementMath.stockDebit(
                new BigDecimal("3.25"), new BigDecimal("1.00")));
    }
}
