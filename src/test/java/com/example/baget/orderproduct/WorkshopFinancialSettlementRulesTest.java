package com.example.baget.orderproduct;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class WorkshopFinancialSettlementRulesTest {
    private static BigDecimal n(String value) { return new BigDecimal(value); }

    @Test
    void onlyExplicitIbanBankTransferIsExemptFromPrro() {
        assertFalse(WorkshopFinancialSettlementRules.requiresPrro("BANK","BANK_TRANSFER"));
        assertTrue(WorkshopFinancialSettlementRules.requiresPrro("BANK","CARD_POS"));
        assertTrue(WorkshopFinancialSettlementRules.requiresPrro("BANK","INTERNET_ACQUIRING"));
        assertTrue(WorkshopFinancialSettlementRules.requiresPrro("BANK","QR_TRANSFER"));
        assertTrue(WorkshopFinancialSettlementRules.requiresPrro("BANK",""));
        assertTrue(WorkshopFinancialSettlementRules.requiresPrro("BRANCH_CASH",""));
        assertTrue(WorkshopFinancialSettlementRules.requiresPrro("CENTRAL_CASH",""));
    }

    @Test
    void refundLimitCannotExceedSourceOrUnallocatedCustomerAdvance() {
        assertEquals(n("60.00"),WorkshopFinancialSettlementRules.maxSettlementAmount(
                n("100.00"),n("20.00"),n("80.00"),n("20.00")));
        assertEquals(n("10.00"),WorkshopFinancialSettlementRules.maxSettlementAmount(
                n("10.00"),n("0.00"),n("100.00"),n("0.00")));
        assertEquals(n("0.00"),WorkshopFinancialSettlementRules.maxSettlementAmount(
                n("100.00"),n("100.00"),n("50.00"),n("0.00")));
        assertEquals(n("0.00"),WorkshopFinancialSettlementRules.maxSettlementAmount(
                n("100.00"),n("0.00"),n("20.00"),n("20.00")));
    }

    @Test
    void invoicePaymentShareIsAllocatedAcrossOrdersAndProducts() {
        assertEquals(n("60.00"),WorkshopFinancialSettlementRules.invoiceProductShare(
                n("100.00"),n("100.00"),n("100.00"),n("60.00"),n("100.00")));
        assertEquals(n("24.00"),WorkshopFinancialSettlementRules.invoiceProductShare(
                n("100.00"),n("60.00"),n("100.00"),n("40.00"),n("100.00")));
        assertEquals(n("15.00"),WorkshopFinancialSettlementRules.invoiceProductShare(
                n("50.00"),n("100.00"),n("100.00"),n("30.00"),n("100.00")));
    }

    @Test
    void rejectsInvalidInvoicePaymentShareInputs() {
        assertThrows(IllegalArgumentException.class,()->WorkshopFinancialSettlementRules.invoiceProductShare(
                n("100.00"),n("100.00"),n("0.00"),n("60.00"),n("100.00")));
    }

    @Test
    void rejectsNegativeAmountsInRefundLimitCalculation() {
        assertThrows(IllegalArgumentException.class,()->WorkshopFinancialSettlementRules.maxSettlementAmount(
                n("100.00"),n("-1.00"),n("100.00"),n("0.00")));
    }
}
