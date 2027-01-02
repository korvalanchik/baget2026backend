package com.example.baget.orderproduct;

import com.example.baget.calculation.estimate.EstimatePreviewResponse;
import com.example.baget.customer.CustomerService;
import com.example.baget.users.UsersRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CalculatedOrderProductDueDateTest {
    @Test
    void persistStoresDueDateOnEachProductRow() throws Exception {
        JdbcTemplate db = mock(JdbcTemplate.class);
        var factory = Validation.buildDefaultValidatorFactory();
        try {
            var service = new CalculatedOrderService(db, mock(com.example.baget.calculation.estimate.EstimatePreviewService.class),
                    mock(InventoryReservations.class), mock(UsersRepository.class), mock(CustomerService.class),
                    new ObjectMapper(), factory.getValidator(), mock(EntityManager.class));
            var commercial = mock(com.example.baget.commercial.CommercialService.class);
            ReflectionTestUtils.setField(service, "commercial", commercial);
            when(db.queryForObject("SELECT id FROM order_products WHERE order_no=? AND revision=? AND client_product_id=?",
                    Long.class, 700L, 3L, "art-1")).thenReturn(77L);

            var draft = new CalculatedOrderRequest.Product("art-1", new ObjectMapper().createObjectNode(), "", List.of());
            var result = new EstimatePreviewResponse(List.of(), new BigDecimal("125.00"), "UAH");
            Class<?> pricedType = Class.forName(CalculatedOrderService.class.getName() + "$Priced");
            Constructor<?> constructor = pricedType.getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            Object priced = constructor.newInstance(draft, result);
            Method persist = CalculatedOrderService.class.getDeclaredMethod(
                    "persist", long.class, long.class, List.class, LocalDate.class, String.class);
            persist.setAccessible(true);

            LocalDate dueDate = LocalDate.of(2027, 2, 12);
            persist.invoke(service, 700L, 3L, List.of(priced), dueDate, "manager");

            var sql = "INSERT INTO order_products(order_no,client_product_id,revision,configuration,calculation,total,due_date,tracking_id) VALUES(?,?,?,?,?,?,?,?)";
            org.mockito.ArgumentCaptor<Object[]> args = org.mockito.ArgumentCaptor.forClass(Object[].class);
            verify(db).update(eq(sql), args.capture());
            assertEquals(Date.valueOf(dueDate), args.getValue()[6]);
            verify(commercial).initialize(700L, 77L, "manager");
        } finally {
            factory.close();
        }
    }
}
