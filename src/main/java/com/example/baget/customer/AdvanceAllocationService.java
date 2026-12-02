package com.example.baget.customer;

import com.example.baget.finance.InvoiceOperationContext;
import com.example.baget.invoices.InvoiceEnums;
import com.example.baget.invoices.InvoiceFinanceService;
import com.example.baget.invoices.InvoiceOrder;
import com.example.baget.invoices.InvoiceOrderRepository;
import com.example.baget.orders.Orders;
import com.example.baget.orders.OrdersRepository;
import com.example.baget.util.TransactionException;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AdvanceAllocationService {

    private final CustomerTransactionRepository customerTxRepository;
    private final InvoiceFinanceService invoiceFinanceService;
    private final InvoiceOrderRepository invoiceOrderRepository;
    private final OrdersRepository ordersRepository;
    private final CustomerTransactionMapper customerTransactionMapper;
    private final com.example.baget.ledger.LedgerService ledgerService;
    private final JdbcTemplate db;

    @Transactional
    public List<CustomerTransactionDTO> allocateAdvance(
            InvoiceOperationContext ctx, BigDecimal requestedAmount, String note) {
        if(requestedAmount==null || requestedAmount.signum()<=0)
            throw new TransactionException("Сума алокації повинна бути більше 0");
        Customer customer=ctx.invoice().getCustomer();
        BigDecimal availableAdvance=customerTxRepository.calculateAvailableAdvance(customer.getCustNo());
        if(availableAdvance.compareTo(BigDecimal.ZERO)<=0)
            throw new TransactionException("У клієнта відсутній доступний аванс");
        if(requestedAmount.compareTo(availableAdvance)>0)
            throw new TransactionException("Сума алокації перевищує доступний аванс");
        BigDecimal invoiceDebt=invoiceFinanceService.calculateInvoiceDebt(ctx.invoice());
        if(invoiceDebt.compareTo(BigDecimal.ZERO)<=0)throw new TransactionException("Інвойс вже оплачено");
        BigDecimal allocationAmount=requestedAmount.min(invoiceDebt);

        BigDecimal legacyUnlinked=db.queryForObject("""
            SELECT COALESCE(SUM(-amount),0) FROM customer_transactions
             WHERE customer_id=? AND type='ADVANCE_ALLOCATION' AND active=1 AND parent_transaction_id IS NULL
            """,BigDecimal.class,customer.getCustNo());
        if(legacyUnlinked.signum()>0)
            throw new TransactionException("Є історичні зарахування авансу без зв'язку з початковим надходженням. Потрібна звірка бухгалтером перед новою алокацією.");

        var sources=db.query("""
            SELECT a.id,a.amount
                    - COALESCE((SELECT SUM(-r.amount) FROM customer_transactions r
                                WHERE r.parent_transaction_id=a.id AND r.type='REFUND' AND r.active=1),0)
                    - COALESCE((SELECT SUM(-x.amount) FROM customer_transactions x
                                WHERE x.parent_transaction_id=a.id AND x.type='ADVANCE_ALLOCATION' AND x.active=1),0)
                    AS available
              FROM customer_transactions a
              JOIN ledger_entries le ON le.customer_tx_id=a.id AND le.direction='IN' AND le.category='CUSTOMER_ADVANCE'
             WHERE a.customer_id=? AND a.type='ADVANCE' AND a.active=1 AND a.amount>0
             ORDER BY a.created_at,a.id
             FOR UPDATE
            """,(rs,n)->new AdvanceSource(rs.getLong("id"),rs.getBigDecimal("available")),customer.getCustNo());
        BigDecimal sourceTotal=sources.stream().map(AdvanceSource::available).filter(x->x.signum()>0)
                .reduce(BigDecimal.ZERO,BigDecimal::add);
        if(sourceTotal.compareTo(allocationAmount)<0)
            throw new TransactionException("Не вдалося розподілити аванс між початковими надходженнями. Потрібна звірка джерел.");

        List<CustomerTransactionDTO> result=new java.util.ArrayList<>();
        BigDecimal left=allocationAmount;
        for(AdvanceSource source:sources) {
            if(left.signum()<=0)break;
            BigDecimal part=left.min(source.available());
            if(part.signum()<=0)continue;
            CustomerTransaction tx=customerTxRepository.save(CustomerTransaction.builder()
                    .customer(customer).branch(ctx.branch()).invoice(ctx.invoice())
                    .type(CustomerTransactionType.ADVANCE_ALLOCATION).amount(part.negate())
                    .parentTransactionId(source.id()).note(note).build());
            result.add(customerTransactionMapper.toDTO(tx));
            if(invoiceFinanceService.usesProductionLedger(ctx.invoice())) {
                var now=java.time.OffsetDateTime.now();
                ledgerService.createEntry(new com.example.baget.ledger.LedgerRequest(ctx.branch(),
                    com.example.baget.ledger.LedgerDirection.OUT,com.example.baget.ledger.LedgerCategory.INTERNAL_TRANSFER_OUT,
                    part,now,ctx.user(),customer.getCustNo(),tx.getId(),ctx.payer(),null,"ADV-ALLOC-"+tx.getId(),note));
                ledgerService.createEntry(new com.example.baget.ledger.LedgerRequest(ctx.branch(),
                    com.example.baget.ledger.LedgerDirection.IN,com.example.baget.ledger.LedgerCategory.INTERNAL_TRANSFER_IN,
                    part,now,ctx.user(),customer.getCustNo(),tx.getId(),ctx.payer(),ctx.invoice().getId(),"ADV-ALLOC-"+tx.getId(),note));
            }
            left=left.subtract(part);
        }
        if(left.signum()!=0)throw new TransactionException("Не вдалося повністю розподілити аванс за початковими джерелами");

        List<InvoiceOrder> invoiceOrders=invoiceOrderRepository.findByInvoice_Id(ctx.invoice().getId());
        if(ctx.invoice().getType()==InvoiceEnums.InvoiceType.SIMPLE) {
            Orders order=invoiceOrders.get(0).getOrder();
            if(order!=null) {
                BigDecimal paid=java.util.Objects.requireNonNullElse(order.getAmountPaid(),BigDecimal.ZERO).add(allocationAmount);
                BigDecimal due=java.util.Objects.requireNonNullElse(order.getAmountDueN(),BigDecimal.ZERO).subtract(allocationAmount);
                order.setAmountPaid(paid); order.setAmountDueN(due);
                order.setIncome(java.util.Objects.requireNonNullElse(order.getIncome(),BigDecimal.ZERO).add(allocationAmount));
                if(invoiceDebt.subtract(allocationAmount).signum()<=0) {
                    if(order.getStatusOrder()!=11&&order.getStatusOrder()!=12)order.setStatusOrder(4);
                } else if(order.getStatusOrder()!=11&&order.getStatusOrder()!=12)order.setStatusOrder(9);
                ordersRepository.save(order);
            }
        }
        invoiceFinanceService.refreshInvoiceStatus(ctx.invoice());
        return List.copyOf(result);
    }

    private record AdvanceSource(long id,BigDecimal available) {}
}