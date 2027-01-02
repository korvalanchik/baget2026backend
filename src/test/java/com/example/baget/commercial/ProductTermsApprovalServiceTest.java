package com.example.baget.commercial;

import com.example.baget.branch.Branch;
import com.example.baget.users.Role;
import com.example.baget.users.User;
import com.example.baget.users.UsersRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.math.BigDecimal;
import java.sql.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProductTermsApprovalServiceTest {
    private JdbcTemplate db;
    private UsersRepository users;
    private ProductTermsApprovalService service;
    private Authentication auth;

    @BeforeEach
    void setUp() {
        db = mock(JdbcTemplate.class);
        users = mock(UsersRepository.class);
        service = new ProductTermsApprovalService(db, users, new ObjectMapper());
        auth = new UsernamePasswordAuthenticationToken("manager", "", List.of());
        User user = new User();
        Role role = new Role();
        role.setName("ROLE_MANAGER");
        user.setRoles(List.of(role));
        Branch branch = new Branch();
        branch.setBranchNo(1L);
        user.setAllowedBranches(Set.of(branch));
        when(users.findByUsername("manager")).thenReturn(Optional.of(user));
    }

    @Test
    void resolvesPriceOnlyProposalWhenNewMeasurementIsWithinTolerance() {
        when(db.queryForList(contains("FROM product_terms_approval"), eq(10L)))
                .thenReturn(List.of(Map.of(
                        "id", 77L,
                        "revision", 2L,
                        "proposal_type", "PRICE",
                        "original_price", new BigDecimal("100.00"),
                        "proposed_price", new BigDecimal("120.00"),
                        "original_due_date", null,
                        "proposed_due_date", null
                )));

        service.measuredPrice(10L, new BigDecimal("100.00"), new BigDecimal("103.00"),
                false, "workshop", "Повторний обмір");

        verify(db).update(contains("SET status='AUTO_RESOLVED'"), eq(3L),
                eq("Повторний обмір"), eq("workshop"), eq(77L));
        verify(db).update(contains("INSERT INTO product_terms_approval_events"),
                eq(77L), eq(3L), eq("PRICE_AUTO_RESOLVED"), eq("workshop"),
                eq("Повторний обмір"), anyString());
    }

    @Test
    void keepsDeadlineProposalWhenPriceNoLongerNeedsApproval() {
        when(db.queryForList(contains("FROM product_terms_approval"), eq(10L)))
                .thenReturn(List.of(Map.of(
                        "id", 78L,
                        "revision", 4L,
                        "proposal_type", "PRICE_AND_DEADLINE",
                        "original_price", new BigDecimal("100.00"),
                        "proposed_price", new BigDecimal("120.00"),
                        "original_due_date", Date.valueOf("2027-01-10"),
                        "proposed_due_date", Date.valueOf("2027-01-15")
                )));

        service.measuredPrice(10L, new BigDecimal("100.00"), new BigDecimal("103.00"),
                false, "workshop", "Повторний обмір");

        verify(db).update(contains("SET proposal_type='DEADLINE'"), eq(5L),
                eq("Повторний обмір"), eq(78L));
        verify(db).update(contains("INSERT INTO product_terms_approval_events"),
                eq(78L), eq(5L), eq("PRICE_AUTO_RESOLVED_DEADLINE_RETAINED"),
                eq("workshop"), eq("Повторний обмір"), anyString());
    }

    @Test
    void readsHistoryForCompletedProductWithoutTakingMutableProductLock() {
        when(db.queryForList(startsWith("SELECT o.BranchNo AS branchNo"), eq(10L)))
                .thenReturn(List.of(Map.of("branchNo", 1L)));
        when(db.queryForList(startsWith("SELECT * FROM product_terms_approval"), eq(10L)))
                .thenReturn(List.of());
        when(db.queryForList(contains("FROM product_terms_approval_events"), eq(10L)))
                .thenReturn(List.of());

        assertDoesNotThrow(() -> service.read(10L, auth));

        verify(db, never()).queryForObject(contains("FOR UPDATE"), any(), any());
    }
}
