package com.example.baget.customer;

import com.example.baget.invoices.Invoice;
import com.example.baget.invoices.InvoiceFinanceService;
import com.example.baget.invoices.InvoiceRepository;
import com.example.baget.ledger.LedgerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CustomerPaymentService {

    private final CustomerTransactionRepository customerTxRepository;
    private final CustomerRepository customerRepository;
    private final InvoiceRepository invoiceRepository;
    private final LedgerRepository ledgerRepository;
    private final InvoiceFinanceService invoiceFinanceService;

    public List<CustomerPaymentDTO> getPaymentsByInvoice(Long invoiceId) {
        return customerTxRepository.findPaymentsByInvoiceId(invoiceId);
    }

    public Page<CustomerLedgerDTO> getCustomerLedger(Long customerId, Pageable pageable) {
        return ledgerRepository.findCustomerLedgerPage(customerId, pageable);
    }

    public CustomerFinanceDTO getCustomerFinance(Long customerId) {

        Customer customer = customerRepository.findById(customerId)
                .orElseThrow();

        BigDecimal balance = ledgerRepository.getCustomerBalance(customerId);
        BigDecimal availableAdvance = customerTxRepository.calculateAvailableAdvance(customerId);
        List<Invoice> openInvoices = invoiceRepository.findActiveInvoices(customerId);

        List<Invoice> eligibleInvoices = openInvoices.stream()
                .filter(i -> i.getStatus() != com.example.baget.invoices.InvoiceEnums.InvoiceStatus.CANCELLED
                        && i.getStatus() != com.example.baget.invoices.InvoiceEnums.InvoiceStatus.DRAFT)
                .toList();

        Map<Long, BigDecimal> debts = invoiceFinanceService.calculateInvoiceDebts(eligibleInvoices);

        List<CustomerInvoiceDTO> invoices = eligibleInvoices.stream()
                .map(invoice -> toInvoiceDto(invoice, debts.get(invoice.getId())))
                .filter(dto -> dto.debt().compareTo(BigDecimal.ZERO) > 0)
                .toList();

        BigDecimal totalDebt = invoices.stream()
                .map(CustomerInvoiceDTO::debt)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // Ledger history is loaded separately, on demand, through the paginated endpoint.
        return new CustomerFinanceDTO(
                customer.getCompany(),
                customer.getMobile(),
                balance,
                availableAdvance,
                totalDebt,
                invoices,
                List.of()
        );
    }

    private CustomerInvoiceDTO toInvoiceDto(Invoice invoice, BigDecimal debt) {
        BigDecimal paid = invoice.getTotalAmount().subtract(debt);
        return new CustomerInvoiceDTO(
                invoice.getId(),
                invoice.getInvoiceNo(),
                invoice.getTotalAmount(),
                paid,
                debt,
                invoice.getCreatedAt()
        );
    }
}