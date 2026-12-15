package com.example.baget.finance;

import com.example.baget.customer.CustomerFinanceDTO;
import com.example.baget.customer.CustomerLedgerDTO;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/customer-payments")
public class CustomerPaymentsController {
    private final CustomerPayments service;

    public CustomerPaymentsController(CustomerPayments service) {
        this.service = service;
    }

    @GetMapping("/orders/{order}/context")
    public java.util.Map<String, Object> context(@PathVariable long order, Authentication a) {
        return service.orderContext(order, a);
    }

    @GetMapping("/{customer}/ledger")
    public Page<CustomerLedgerDTO> ledger(
            @PathVariable long customer,
            @RequestParam long branch,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            Authentication a) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.unsorted());
        return service.ledger(customer, branch, pageable, a);
    }

    @GetMapping("/{customer}")
    public CustomerFinanceDTO read(@PathVariable long customer, @RequestParam long branch, Authentication a) {
        return service.read(customer, branch, a);
    }

    @PostMapping("/{customer}")
    public com.fasterxml.jackson.databind.JsonNode pay(
            @PathVariable long customer,
            @Valid @RequestBody CustomerPayments.Payment r,
            Authentication a) {
        return service.pay(customer, r, a);
    }
}
