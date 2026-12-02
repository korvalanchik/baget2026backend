package com.example.baget.orderproduct;

import java.math.BigDecimal;
import java.math.RoundingMode;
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

    /** Allocates an invoice-level payment to one product by its order and product value shares. */
    public static BigDecimal invoiceProductShare(BigDecimal sourceAmount,BigDecimal orderAmount,
                                                 BigDecimal invoiceOrdersTotal,BigDecimal productAmount,
                                                 BigDecimal orderProductsTotal) {
        Objects.requireNonNull(sourceAmount,"sourceAmount");
        Objects.requireNonNull(orderAmount,"orderAmount");
        Objects.requireNonNull(invoiceOrdersTotal,"invoiceOrdersTotal");
        Objects.requireNonNull(productAmount,"productAmount");
        Objects.requireNonNull(orderProductsTotal,"orderProductsTotal");
        if(sourceAmount.signum()<0 || orderAmount.signum()<0 || invoiceOrdersTotal.signum()<=0
                || productAmount.signum()<0 || orderProductsTotal.signum()<=0)
            throw new IllegalArgumentException("Invoice and product share amounts are invalid");
        BigDecimal orderShare=orderAmount.divide(invoiceOrdersTotal,12,RoundingMode.HALF_UP);
        BigDecimal productShare=productAmount.divide(orderProductsTotal,12,RoundingMode.HALF_UP);
        return sourceAmount.multiply(orderShare).multiply(productShare).setScale(2,RoundingMode.HALF_UP);
    }
}
