package com.example.baget.orderproduct;

import com.example.baget.calculation.preview.PreviewException;
import com.example.baget.users.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import java.math.BigDecimal;
import java.util.*;
import static com.example.baget.orderproduct.WorkshopRules.State.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkshopServiceTest {
    JdbcTemplate db;
    InventoryReservations reservations;
    WorkshopService service;
    Authentication auth;
    UsersRepository users;
    static BigDecimal n(String s) { return new BigDecimal(s); }
    WorkshopService.Product product(boolean confirmed) {
        var line=new ProductionService.Line(1,10,"art-1",100,"Матеріал","FRAME","METER",n("5"),n("5"),null,null,n("10"),n("50"),true);
        return new WorkshopService.Product(10,"art-1",null,IN_PROGRESS,2,n("300"),n("400"),"Обмір","master",null,null,
            confirmed,null,null,null,new ObjectMapper().createObjectNode(),List.of(line),List.of(),Map.of(),true,false,null,List.of());
    }
    void setView(boolean confirmed) { doReturn(new WorkshopService.View(1,7,2,true,false,List.of(product(confirmed)),List.of())).when(service).view(1,auth); }
    @BeforeEach void setup() {
        db=mock(JdbcTemplate.class); reservations=mock(InventoryReservations.class); users=mock(UsersRepository.class);
        var user=new User(); var role=new Role(); role.setName("ROLE_FOREMAN"); user.setRoles(List.of(role));
        when(users.findByUsername("master")).thenReturn(Optional.of(user));
        auth=new UsernamePasswordAuthenticationToken("master","",List.of());
        service=spy(new WorkshopService(db,mock(CalculatedOrderService.class),mock(ProductionService.class),reservations,users,new ObjectMapper(),mock(ReworkService.class)));
        org.springframework.test.util.ReflectionTestUtils.setField(service,"commercial",mock(com.example.baget.commercial.CommercialService.class));
        when(db.queryForList("SELECT OrderNo FROM orders WHERE OrderNo=? FOR UPDATE",Long.class,1L)).thenReturn(List.of(1L));
        when(db.queryForObject("SELECT production_finalized FROM orders WHERE OrderNo=?",Boolean.class,1L)).thenReturn(false);
        when(db.queryForObject("SELECT COUNT(*) FROM order_products p WHERE p.order_no=? AND p.active=1 AND p.production_state='STOPPED' AND NOT EXISTS(SELECT 1 FROM product_stop_financial_settlements fs WHERE fs.product_id=p.id AND (fs.decision='KEEP_ADVANCE' OR (fs.decision='REFUND' AND (fs.requires_prro=0 OR fs.prro_status='FISCALIZED'))))",Long.class,1L)).thenReturn(0L);
        when(db.queryForObject("SELECT COUNT(*) FROM order_products WHERE order_no=? AND active=1 AND production_confirmed=1",Long.class,1L)).thenReturn(0L);
        when(db.queryForObject(contains("p.production_state='STOPPED'"),eq(Long.class),eq(1L))).thenReturn(0L);
        when(db.queryForObject("SELECT COUNT(*) FROM invoice_orders io WHERE io.order_no=? AND NOT EXISTS(SELECT 1 FROM invoice_products ip WHERE ip.invoice_id=io.invoice_id)",Long.class,1L)).thenReturn(0L);
        setView(false);
    }
    @Test void staleRevisionStopsBeforeTakingOverOrPosting() {
        assertThrows(PreviewException.class,()->service.complete(1,10,6,auth));
        verifyNoInteractions(reservations);
        verify(db,never()).update(eq("UPDATE orders SET workshop_mode=1 WHERE OrderNo=?"),anyLong());
    }
    @Test void anotherProductsIdCannotBeUsed() {
        assertThrows(PreviewException.class,()->service.complete(1,99,7,auth));
        verifyNoInteractions(reservations);
    }
    @Test void repeatedCompletionCannotPostAgain() {
        setView(true);
        assertThrows(PreviewException.class,()->service.complete(1,10,7,auth));
        verifyNoInteractions(reservations);
    }
    @Test void otherProductsReservationsAreProtectedEvenWithinSameOrder() {
        when(db.queryForObject("SELECT CAST(OnHand AS DECIMAL(24,6)) FROM parts WHERE PartNo=?",BigDecimal.class,100L)).thenReturn(n("10"));
        when(db.queryForObject("SELECT COALESCE(SUM(reserved),0) FROM material_reservations WHERE part_no=? AND active=1 AND order_product_id<>?",BigDecimal.class,100L,10L)).thenReturn(n("6"));
        assertThrows(PreviewException.class,()->service.complete(1,10,7,auth));
        verify(reservations).lockParts(new TreeSet<>(List.of(100L)));
        verify(reservations,never()).releaseProduct(anyLong(),anyString());
        verify(db,never()).update(eq("UPDATE parts SET OnHand=? WHERE PartNo=?"),any(),anyLong());
    }
    @Test void completionReleasesOnlySelectedProductAndPostsOnce() {
        when(db.queryForObject("SELECT CAST(OnHand AS DECIMAL(24,6)) FROM parts WHERE PartNo=?",BigDecimal.class,100L)).thenReturn(n("10"));
        when(db.queryForObject("SELECT COALESCE(SUM(reserved),0) FROM material_reservations WHERE part_no=? AND active=1 AND order_product_id<>?",BigDecimal.class,100L,10L)).thenReturn(n("5"));
        when(db.queryForObject("SELECT COUNT(*) FROM order_products WHERE order_no=? AND active=1 AND production_confirmed=0 AND production_state<>'STOPPED'",Long.class,1L)).thenReturn(1L);
        when(db.queryForObject("SELECT COALESCE(SUM(actual_total),0) FROM order_products WHERE order_no=? AND active=1 AND production_confirmed=1",BigDecimal.class,1L)).thenReturn(n("50"));
        service.complete(1,10,7,auth);
        verify(reservations).releaseProduct(10,"master");
        verify(reservations,never()).release(anyLong(),anyString());
        verify(db).update("UPDATE parts SET OnHand=? WHERE PartNo=?",n("5"),100L);
        verify(db).update("UPDATE orders SET production_finalized=?,production_total=?,StatusOrder=CASE WHEN StatusOrder IN (1,2,3,5,10) THEN ? ELSE StatusOrder END WHERE OrderNo=?",false,n("50"),2,1L);
    }
    @Test void nonForemanCannotMutateEvenWithForgedAuthenticationAuthorities() {
        when(users.findByUsername("master")).thenReturn(Optional.empty());
        assertThrows(PreviewException.class,()->service.complete(1,10,7,auth));
        verifyNoInteractions(reservations);
    }
    @Test void savedActualsReplaceDemandWithoutPhysicalConsumption() {
        when(db.queryForObject("SELECT COUNT(*) FROM order_products WHERE order_no=? AND active=1 AND production_confirmed=0 AND production_state<>'STOPPED'",Long.class,1L)).thenReturn(1L);
        when(db.queryForObject("SELECT COALESCE(SUM(actual_total),0) FROM order_products WHERE order_no=? AND active=1 AND production_confirmed=1",BigDecimal.class,1L)).thenReturn(n("0"));
        service.save(1,10,new WorkshopService.Correction(7,n("300"),n("400"),"Уточнено витрату",List.of(new ProductionService.Actual(1,n("3"),n("300"),n("400")))),auth);
        verify(reservations).productionDemand(10,100,n("3"),"master");
        verify(reservations).refillPart(100,"master");
        verify(db,never()).update(startsWith("UPDATE parts SET OnHand"),any(Object[].class));
        verify(db,never()).update(startsWith("INSERT INTO inventory_movements"),any(Object[].class));
        verify(db).update("UPDATE order_products SET production_started_at=COALESCE(production_started_at,CURRENT_TIMESTAMP(6)) WHERE id=?",10L);
    }
    @Test void measurementsRequireOnlyTheSelectedProductsLines() {
        var wrong=new ProductionService.Actual(999,n("1"),null,null);
        assertThrows(PreviewException.class,()->service.save(1,10,new WorkshopService.Correction(7,n("300"),n("400"),"Переміряв",List.of(wrong)),auth));
        verifyNoInteractions(reservations);
    }
    @Test void stoppingBeforeProductionOnlyReleasesReservations() {
        when(db.queryForMap("SELECT COUNT(*) AS total,COUNT(actual_consumption) AS saved FROM items WHERE order_product_id=?",10L))
            .thenReturn(Map.of("total",1L,"saved",0L));
        when(db.query(eq("SELECT part_no,reserved FROM material_reservations WHERE order_product_id=? AND active=1 ORDER BY part_no,id"),
                any(org.springframework.jdbc.core.RowMapper.class),eq(10L)))
            .thenReturn(List.<Object[]>of(new Object[]{100L,n("5")}));
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"settleStoppedInventory",10L,false,"master");
        verify(reservations).releaseProduct(10L,"master");
        verify(db,never()).update(startsWith("UPDATE parts SET OnHand"),any(Object[].class));
        verify(db,never()).update(startsWith("INSERT INTO inventory_movements"),any(Object[].class));
    }

    @Test void stoppingAfterSavedActualsPostsActualQuantityNotReservation() {
        when(db.queryForMap("SELECT COUNT(*) AS total,COUNT(actual_consumption) AS saved FROM items WHERE order_product_id=?",10L))
            .thenReturn(Map.of("total",1L,"saved",1L));
        when(db.query(eq("SELECT part_no,reserved FROM material_reservations WHERE order_product_id=? AND active=1 ORDER BY part_no,id"),
                any(org.springframework.jdbc.core.RowMapper.class),eq(10L)))
            .thenReturn(List.<Object[]>of(new Object[]{100L,n("5")}));
        when(db.query(eq("SELECT ItemNo,PartNo,actual_consumption FROM items WHERE order_product_id=? AND stock_material=1 ORDER BY ItemNo"),
                any(org.springframework.jdbc.core.RowMapper.class),eq(10L)))
            .thenReturn(List.<Object[]>of(new Object[]{1L,100L,n("3")}));
        when(db.queryForObject("SELECT CAST(OnHand AS DECIMAL(24,6)) FROM parts WHERE PartNo=? FOR UPDATE",BigDecimal.class,100L)).thenReturn(n("10"));
        when(db.queryForObject("SELECT COALESCE(SUM(reserved),0) FROM material_reservations WHERE part_no=? AND active=1 AND order_product_id<>?",BigDecimal.class,100L,10L)).thenReturn(n("2"));
        when(db.queryForObject("SELECT order_no FROM order_products WHERE id=?",Long.class,10L)).thenReturn(1L);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"settleStoppedInventory",10L,true,"master");
        verify(db).update("UPDATE parts SET OnHand=? WHERE PartNo=?",n("7"),100L);
        verify(db).update("INSERT INTO inventory_movements(order_no,item_no,part_no,quantity_delta,stock_before,stock_after,actor) VALUES(?,?,?,?,?,?,?)",
                1L,1L,100L,n("-3"),n("10"),n("7"),"master");
        verify(db,never()).update(startsWith("UPDATE items SET actual_consumption"),any(Object[].class));
        verify(reservations).releaseProduct(10L,"master");
    }

    @Test void stoppingAfterStartWithoutSavedActualsUsesReservedQuantity() {
        when(db.queryForMap("SELECT COUNT(*) AS total,COUNT(actual_consumption) AS saved FROM items WHERE order_product_id=?",10L))
            .thenReturn(Map.of("total",1L,"saved",0L));
        when(db.query(eq("SELECT part_no,reserved FROM material_reservations WHERE order_product_id=? AND active=1 ORDER BY part_no,id"),
                any(org.springframework.jdbc.core.RowMapper.class),eq(10L)))
            .thenReturn(List.<Object[]>of(new Object[]{100L,n("5")}));
        when(db.query(eq("SELECT ItemNo,PartNo,actual_consumption FROM items WHERE order_product_id=? AND stock_material=1 ORDER BY ItemNo"),
                any(org.springframework.jdbc.core.RowMapper.class),eq(10L)))
            .thenReturn(List.<Object[]>of(new Object[]{1L,100L,null}));
        when(db.queryForObject("SELECT CAST(OnHand AS DECIMAL(24,6)) FROM parts WHERE PartNo=? FOR UPDATE",BigDecimal.class,100L)).thenReturn(n("10"));
        when(db.queryForObject("SELECT COALESCE(SUM(reserved),0) FROM material_reservations WHERE part_no=? AND active=1 AND order_product_id<>?",BigDecimal.class,100L,10L)).thenReturn(n("2"));
        when(db.queryForObject("SELECT order_no FROM order_products WHERE id=?",Long.class,10L)).thenReturn(1L);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(service,"settleStoppedInventory",10L,true,"master");
        verify(db).update("UPDATE items SET actual_consumption=? WHERE order_product_id=? AND ItemNo=?",n("5"),10L,1L);
        verify(db).update("UPDATE parts SET OnHand=? WHERE PartNo=?",n("5"),100L);
    }

}
