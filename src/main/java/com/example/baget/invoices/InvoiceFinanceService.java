package com.example.baget.invoices;

import com.example.baget.customer.CustomerTransactionRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class InvoiceFinanceService {

    private final CustomerTransactionRepository customerTxRepository;
    private final InvoiceRepository invoiceRepository;
    private final com.example.baget.ledger.LedgerRepository ledgerRepository;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    public boolean usesProductionLedger(Invoice invoice) {
        return db.queryForObject(
                "SELECT COUNT(*) FROM invoice_orders io JOIN orders o ON o.OrderNo=io.order_no WHERE io.invoice_id=? AND o.calculation_revision>0",
                Long.class,
                invoice.getId()
        ) > 0;
    }

    /**
     * Calculates debts for a group of invoices using a fixed number of aggregate queries.
     * The calculation intentionally preserves the same legacy/production-ledger split
     * as calculateInvoiceDebt(Invoice).
     */
    public Map<Long, BigDecimal> calculateInvoiceDebts(List<Invoice> invoices) {
        if (invoices == null || invoices.isEmpty()) {
            return Map.of();
        }

        List<Long> invoiceIds = invoices.stream()
                .map(Invoice::getId)
                .toList();

        String placeholders = String.join(",", Collections.nCopies(invoiceIds.size(), "?"));
        Object[] args = invoiceIds.toArray();

        Set<Long> productionLedgerInvoiceIds = new HashSet<>(db.queryForList(
                "SELECT DISTINCT io.invoice_id " +
                        "FROM invoice_orders io " +
                        "JOIN orders o ON o.OrderNo=io.order_no " +
                        "WHERE io.invoice_id IN (" + placeholders + ") " +
                        "AND o.calculation_revision>0",
                Long.class,
                args
        ));

        List<Long> productionInvoiceIds = invoiceIds.stream()
                .filter(productionLedgerInvoiceIds::contains)
                .toList();
        List<Long> legacyInvoiceIds = invoiceIds.stream()
                .filter(id -> !productionLedgerInvoiceIds.contains(id))
                .toList();

        Map<Long, BigDecimal> legacyPayments = new HashMap<>();
        Map<Long, BigDecimal> legacyAllocations = new HashMap<>();
        if (!legacyInvoiceIds.isEmpty()) {
            String legacyPlaceholders = String.join(",", Collections.nCopies(legacyInvoiceIds.size(), "?"));
            db.query(
                    "SELECT invoice_id, " +
                            "COALESCE(SUM(CASE WHEN type='PAYMENT' THEN amount ELSE 0 END),0) AS paid, " +
                            "ABS(COALESCE(SUM(CASE WHEN type='ADVANCE_ALLOCATION' THEN amount ELSE 0 END),0)) AS allocated " +
                            "FROM customer_transactions " +
                            "WHERE active=1 AND invoice_id IN (" + legacyPlaceholders + ") " +
                            "GROUP BY invoice_id",
                    legacyInvoiceIds.toArray(),
                    rs -> {
                        while (rs.next()) {
                            long invoiceId = rs.getLong("invoice_id");
                            legacyPayments.put(invoiceId, rs.getBigDecimal("paid"));
                            legacyAllocations.put(invoiceId, rs.getBigDecimal("allocated"));
                        }
                    }
            );
        }

        Map<Long, BigDecimal> ledgerDebts = new HashMap<>();
        if (!productionInvoiceIds.isEmpty()) {
            String ledgerPlaceholders = String.join(",", Collections.nCopies(productionInvoiceIds.size(), "?"));
            db.query(
                    "SELECT invoice_id, " +
                            "COALESCE(SUM(CASE WHEN direction='OUT' THEN amount ELSE -amount END),0) AS debt " +
                            "FROM ledger_entries " +
                            "WHERE invoice_id IN (" + ledgerPlaceholders + ") " +
                            "GROUP BY invoice_id",
                    productionInvoiceIds.toArray(),
                    rs -> {
                        while (rs.next()) {
                            ledgerDebts.put(rs.getLong("invoice_id"), rs.getBigDecimal("debt"));
                        }
                    }
            );
        }

        Map<Long, BigDecimal> result = new HashMap<>();
        for (Invoice invoice : invoices) {
            Long invoiceId = invoice.getId();
            BigDecimal debt;
            if (productionLedgerInvoiceIds.contains(invoiceId)) {
                debt = ledgerDebts.getOrDefault(invoiceId, BigDecimal.ZERO);
            } else {
                BigDecimal paid = legacyPayments.getOrDefault(invoiceId, BigDecimal.ZERO);
                BigDecimal allocated = legacyAllocations.getOrDefault(invoiceId, BigDecimal.ZERO);
                debt = invoice.getTotalAmount().subtract(paid).subtract(allocated);
            }
            result.put(invoiceId, debt.max(BigDecimal.ZERO));
        }
        return result;
    }

    public BigDecimal calculateInvoiceDebt(Invoice invoice) {

        if (usesProductionLedger(invoice)) {
            return ledgerRepository.calculateInvoiceDebt(invoice.getId()).max(BigDecimal.ZERO);
        }
        Long invoiceId = invoice.getId();

        BigDecimal paid = customerTxRepository.totalPayments(invoiceId);

        BigDecimal allocated = customerTxRepository.totalAdvanceAllocated(invoiceId);

        return invoice.getTotalAmount()
                .subtract(paid)
                .subtract(allocated)
                .max(BigDecimal.ZERO);
    }

    @Transactional
    public void refreshInvoiceStatus(Invoice invoice) {

        BigDecimal debt =
                calculateInvoiceDebt(invoice);

        if (debt.compareTo(BigDecimal.ZERO) == 0) {

            invoice.setStatus(
                    InvoiceEnums.InvoiceStatus.PAID);

        } else if (
                debt.compareTo(invoice.getTotalAmount()) < 0) {

            invoice.setStatus(
                    InvoiceEnums.InvoiceStatus.PARTIALLY_PAID);

        } else {

            invoice.setStatus(
                    InvoiceEnums.InvoiceStatus.ISSUED);
        }

        invoiceRepository.save(invoice);
    }
}