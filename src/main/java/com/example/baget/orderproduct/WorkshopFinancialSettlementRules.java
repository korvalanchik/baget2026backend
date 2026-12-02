package com.example.baget.orderproduct;

import java.math.BigDecimal;
import java.util.Objects;

/** Pure financial rules for settling customer advances after a workshop stop. */
public final class WorkshopFinancialSettlementRules {
    private WorkshopFinancialSettlementRules() {}

    /** Unknown instruments are treated conservatively: they must not bypass PRRO. */
    public static boolean requiresPrro(String accountKind,String instrument) {
        if ("BRANCH_CASH".equals(accountKind) || "CENTRAL_CASH".equals(accountKind)) return true;
        if ("BANK".equals(accountKind) && "BANK_TRANSFER".equals(instrument)) return false;
        return true;
    }

    public static BigDecimal maxSettlementAmount(BigDecimal sourceAmount,BigDecimal alreadyRefunded,
                                                  BigDecimal availableAdvance,BigDecimal alreadyRetained) {
        Objects.requireNonNull(sourceAmount,"sourceAmount");
        Objects.requireNonNull(alreadyRefunded,"alreadyRefunded");
        Objects.requireNonNull(availableAdvance,"availableAdvance");
        Objects.requireNonNull(alreadyRetained,"alreadyRetained");
        if(sourceAmount.signum()<0 || alreadyRefunded.signum()<0 || availableAdvance.signum()<0 || alreadyRetained.signum()<0)
            throw new IllegalArgumentException("Financial settlement amounts must be non-negative");
        BigDecimal sourceRemaining=sourceAmount.subtract(alreadyRefunded).max(BigDecimal.ZERO);
        BigDecimal customerAvailable=availableAdvance.subtract(alreadyRetained).max(BigDecimal.ZERO);
        return sourceRemaining.min(customerAvailable);
    }
}
