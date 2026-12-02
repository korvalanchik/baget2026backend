package com.example.baget.cash;

import com.example.baget.users.Role;
import com.example.baget.users.User;
import com.example.baget.users.UsersRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CashRefundInvoiceLinkTest {
    @Test
    void financeOperatorCanRefundFromAnotherOwnBranchAndLedgerKeepsInvoiceLink() {
        JdbcTemplate db=mock(JdbcTemplate.class);
        UsersRepository users=mock(UsersRepository.class);
        User accountant=new User();
        accountant.setEnabled(true);
        Role role=new Role(); role.setName("ROLE_ACCOUNTANT");
        accountant.setRoles(List.of(role));
        when(users.findByUsername("accountant")).thenReturn(Optional.of(accountant));
        when(db.queryForList("SELECT * FROM cash_accounts WHERE id=? FOR UPDATE",10L))
                .thenReturn(List.of(Map.of("id",10L,"kind","BRANCH_CASH","branch_no",8L,"initialized",true)));
        when(db.queryForObject("SELECT id FROM cash_control WHERE id=1 FOR UPDATE",Integer.class)).thenReturn(1);
        when(db.queryForObject("SELECT COUNT(*) FROM branch_commercial_settings WHERE branch_no=? AND mode='OWN'",Long.class,8L)).thenReturn(1L);
        when(db.queryForObject(startsWith("SELECT COALESCE(SUM(CASE"),eq(BigDecimal.class),eq(10L))).thenReturn(new BigDecimal("100.00"));
        when(db.queryForObject("SELECT LAST_INSERT_ID()",Long.class)).thenReturn(501L);

        CashService service=new CashService(db,users,new ObjectMapper());
        var authentication=new UsernamePasswordAuthenticationToken("accountant","",List.of());

        service.refundCustomer(10L,new BigDecimal("25.00"),7L,80L,120L,
                "STOP-REFUND-1","Повернення за рахунком",authentication,77L);

        verify(db).update(contains("customer_id,customer_tx_id,payer_id,order_id,invoice_id,reference,note"),
                any(),any(),any(),any(),any(),any(),any(),any(),eq(77L),any(),any());
        verify(db,never()).queryForObject(contains("BranchNo"),any(),any());
    }
}
