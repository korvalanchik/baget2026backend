package com.example.baget.customer;

import com.example.baget.finance.InvoiceOperationContext;
import com.example.baget.invoices.Invoice;
import com.example.baget.invoices.InvoiceFinanceService;
import com.example.baget.invoices.InvoiceOrderRepository;
import com.example.baget.orders.OrdersRepository;
import com.example.baget.users.User;
import com.example.baget.branch.Branch;
import com.example.baget.util.TransactionException;
import com.example.baget.ledger.LedgerService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdvanceAllocationServiceTest {
    private static BigDecimal n(String value) { return new BigDecimal(value); }

    @Test
    @SuppressWarnings({"unchecked","rawtypes"})
    void splitsAdvanceAllocationAndLinksEachPartToItsOriginalDeposit() {
        var db=mock(JdbcTemplate.class);
        var txRepository=mock(CustomerTransactionRepository.class);
        var finance=mock(InvoiceFinanceService.class);
        var mapper=mock(CustomerTransactionMapper.class);
        var ledger=mock(LedgerService.class);
        var customer=mock(Customer.class);
        var invoice=mock(Invoice.class);
        when(customer.getCustNo()).thenReturn(7L);
        when(invoice.getCustomer()).thenReturn(customer);
        when(txRepository.calculateAvailableAdvance(7L)).thenReturn(n("100.00"));
        when(finance.calculateInvoiceDebt(invoice)).thenReturn(n("100.00"));
        when(finance.usesProductionLedger(invoice)).thenReturn(true);
        when(db.queryForObject(contains("ADVANCE_ALLOCATION"),eq(BigDecimal.class),eq(7L))).thenReturn(BigDecimal.ZERO);
        doReturn(List.of(new AdvanceAllocationService.AdvanceSource(101L,n("30.00")),
                         new AdvanceAllocationService.AdvanceSource(102L,n("70.00"))))
                .when(db).query(anyString(),any(RowMapper.class),any(Object[].class));
        when(txRepository.save(any(CustomerTransaction.class))).thenAnswer(call -> {
            CustomerTransaction tx=call.getArgument(0);
            tx.setId(tx.getParentTransactionId()==101L?501L:502L);
            return tx;
        });
        when(mapper.toDTO(any(CustomerTransaction.class))).thenReturn(mock(CustomerTransactionDTO.class));

        var service=new AdvanceAllocationService(txRepository,finance,mock(InvoiceOrderRepository.class),
                mock(OrdersRepository.class),mapper,ledger,db);
        var context=new InvoiceOperationContext(mock(User.class),mock(Branch.class),customer,mock(Customer.class),invoice);

        var result=service.allocateAdvance(context,n("80.00"),"Зарахування авансу");

        assertEquals(2,result.size());
        var captor=org.mockito.ArgumentCaptor.forClass(CustomerTransaction.class);
        verify(txRepository,times(2)).save(captor.capture());
        var saved=captor.getAllValues();
        assertEquals(101L,saved.get(0).getParentTransactionId());
        assertEquals(n("-30.00"),saved.get(0).getAmount());
        assertEquals(102L,saved.get(1).getParentTransactionId());
        assertEquals(n("-50.00"),saved.get(1).getAmount());
        verify(ledger,times(4)).createEntry(any());
        verify(finance).refreshInvoiceStatus(invoice);
    }

    @Test
    @SuppressWarnings({"unchecked","rawtypes"})
    void refusesNewAllocationWhenLegacyUnlinkedAllocationsNeedReconciliation() {
        var db=mock(JdbcTemplate.class);
        var txRepository=mock(CustomerTransactionRepository.class);
        var finance=mock(InvoiceFinanceService.class);
        var customer=mock(Customer.class);
        var invoice=mock(Invoice.class);
        when(customer.getCustNo()).thenReturn(7L);
        when(invoice.getCustomer()).thenReturn(customer);
        when(txRepository.calculateAvailableAdvance(7L)).thenReturn(n("100.00"));
        when(finance.calculateInvoiceDebt(invoice)).thenReturn(n("100.00"));
        when(db.queryForObject(contains("ADVANCE_ALLOCATION"),eq(BigDecimal.class),eq(7L))).thenReturn(n("25.00"));

        var service=new AdvanceAllocationService(txRepository,finance,mock(InvoiceOrderRepository.class),
                mock(OrdersRepository.class),mock(CustomerTransactionMapper.class),mock(LedgerService.class),db);
        var context=new InvoiceOperationContext(mock(User.class),mock(Branch.class),customer,mock(Customer.class),invoice);

        assertThrows(TransactionException.class,()->service.allocateAdvance(context,n("20.00"),"test"));
        verify(txRepository,never()).save(any());
        verify(db,never()).query(anyString(),any(RowMapper.class),any(Object[].class));
    }
}
