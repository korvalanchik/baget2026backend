package com.example.baget.orderproduct;

import com.example.baget.calculation.preview.PreviewException;
import com.example.baget.users.UsersRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import static com.example.baget.orderproduct.WorkshopRules.State;

@Service
@Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
public class WorkshopService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.example.baget.commercial.CommercialService commercial;
    @org.springframework.beans.factory.annotation.Autowired
    private com.example.baget.cash.CashService cash;
    private final JdbcTemplate db;
    private final CalculatedOrderService orders;
    private final ProductionService production;
    private final InventoryReservations reservations;
    private final UsersRepository users;
    private final ObjectMapper json;
    private final ReworkService reworks;
    public WorkshopService(JdbcTemplate db, CalculatedOrderService orders, ProductionService production,
            InventoryReservations reservations, UsersRepository users, ObjectMapper json, ReworkService reworks) {
        this.db=db; this.orders=orders; this.production=production; this.reservations=reservations; this.users=users; this.json=json; this.reworks=reworks;
    }
    public record Event(long revision,String action,String actor,String note,LocalDateTime at,JsonNode snapshot) {}
    public record Product(long id,String name,State state,long revision,BigDecimal widthMm,BigDecimal heightMm,
            String note,String master,LocalDateTime acceptedAt,LocalDateTime completedAt,boolean confirmed,
            BigDecimal total,Long confirmedRevision,JsonNode confirmedCalculation,JsonNode configuration,
            List<ProductionService.Line> lines,List<Event> events,Map<String,Object> rework,
            boolean materialSettled,List<MaterialSettlement> materialSettlements, boolean financialSettled,FinancialSettlement financialSettlement,List<FinancialSettlement> financialSettlements) {}
    public record MaterialSettlement(long partNo,BigDecimal taken,BigDecimal used,BigDecimal returned,
            BigDecimal scrapped,String note,String actor,LocalDateTime at) {}
    public record MaterialSettlementLine(@Positive long partNo,
            @NotNull @DecimalMin("0") @DecimalMax("999999999") @Digits(integer=9,fraction=6) BigDecimal taken,
            @NotNull @DecimalMin("0") @DecimalMax("999999999") @Digits(integer=9,fraction=6) BigDecimal used,
            @NotNull @DecimalMin("0") @DecimalMax("999999999") @Digits(integer=9,fraction=6) BigDecimal returned,
            @NotNull @DecimalMin("0") @DecimalMax("999999999") @Digits(integer=9,fraction=6) BigDecimal scrapped,
            @Size(max=1000) String note) {}
    public record MaterialSettlementRequest(@Positive long expectedRevision,
            @NotEmpty @Size(max=500) List<@NotNull @Valid MaterialSettlementLine> lines) {}
    public record FinancialSettlement(long id,Long sourceTransactionId,String sourceType,Long invoiceId,String decision,BigDecimal amount,String reasonCode,String note,Long refundTransactionId,Long cashAccountId,Long refundCashAccountId,boolean requiresPrro,String prroStatus,String actor,LocalDateTime at) {}
    public record StopRequestView(long id,String initiator,String reasonType,String reasonCode,String note,String actor,
            LocalDateTime at,String status,List<Long> productIds) {}
    public record View(long orderNo,long revision,int status,boolean canEdit,boolean canSettleFinance,
            List<Product> products,List<StopRequestView> stopRequests) {}
    public enum FinancialDecision { KEEP_ADVANCE, KEEP_PAYMENT, REFUND, NO_PAYMENT }
    public record StopFinancialRequest(@Positive long expectedRevision,@Positive Long sourceTransactionId,@NotNull FinancialDecision decision,@NotNull @DecimalMin("0") @DecimalMax("999999999.99") @Digits(integer=9,fraction=2) BigDecimal amount,@NotBlank @Pattern(regexp="COMPANY_FAULT|CLIENT_REQUEST|OTHER") String reasonCode,@jakarta.validation.constraints.Pattern(regexp="CARD_POS|INTERNET_ACQUIRING|QR_TRANSFER|BANK_TRANSFER") String paymentInstrument,@Positive Long refundCashAccountId,@Size(max=1000) String note) {}
    public record Correction(@Positive long expectedRevision,
            @NotNull @Positive @DecimalMax("999999") @Digits(integer=6,fraction=3) BigDecimal widthMm,
            @NotNull @Positive @DecimalMax("999999") @Digits(integer=6,fraction=3) BigDecimal heightMm,
            @NotBlank @Size(max=2000) String note,
            @NotEmpty @Size(max=5000) List<ProductionService.@NotNull @Valid Actual> lines) {}
    public record Transition(@Positive long expectedRevision,@NotNull State state,@Size(max=2000) String note) {}
    private boolean foreman(Authentication auth) {
        if(auth==null || !auth.isAuthenticated()) return false;
        return users.findByUsername(auth.getName()).map(u->u.getRoles().stream()
                .anyMatch(r->Set.of("ROLE_ADMIN","ROLE_FOREMAN").contains(r.getName()))).orElse(false);
    }
    public View view(long id,Authentication auth) {
        var order=orders.readForWorkshop(id,auth); // Database roles and branch scope are authoritative.
        var lines=production.view(id,auth).lines();
        var products=db.query("SELECT * FROM order_products WHERE order_no=? AND active=1 ORDER BY id",(rs,n)-> {
            long pid=rs.getLong("id");
            return new Product(pid,rs.getString("client_product_id"),State.valueOf(rs.getString("production_state")),
                rs.getLong("production_revision"),rs.getBigDecimal("measured_width_mm"),rs.getBigDecimal("measured_height_mm"),
                rs.getString("workshop_note"),rs.getString("assigned_master"),rs.getObject("accepted_at",LocalDateTime.class),
                rs.getObject("completed_at",LocalDateTime.class),rs.getBoolean("production_confirmed"),rs.getBigDecimal("actual_total"),
                rs.getObject("confirmed_revision",Long.class),decode(rs.getString("confirmed_calculation")),decode(rs.getString("configuration")),
                lines.stream().filter(l->l.productId()==pid).toList(),events(pid),reworks.view(id,pid),
                materialSettled(pid,lines.stream().filter(l->l.productId()==pid).toList()),materialSettlements(pid),financialSettled(pid),financialSettlement(pid),financialSettlements(pid));
        },id);
        return new View(id,order.revision(),order.statusOrder(),foreman(auth),financeOperator(auth),products,stopRequests(id));
    }
    public List<StopRequestView> stopRequestsForOrder(long orderNo,Authentication auth) {
        orders.readForWorkshop(orderNo,auth);
        return stopRequests(orderNo);
    }
    private List<StopRequestView> stopRequests(long orderNo) {
        return db.query("SELECT id,initiator,reason_type,reason_code,note,actor,created_at,status FROM workshop_stop_requests WHERE order_no=? ORDER BY created_at DESC,id DESC",
            (rs,n)->{
                long requestId=rs.getLong("id");
                var productIds=db.queryForList("SELECT product_id FROM workshop_stop_request_products WHERE request_id=? ORDER BY product_id",Long.class,requestId);
                return new StopRequestView(requestId,rs.getString("initiator"),rs.getString("reason_type"),rs.getString("reason_code"),
                    rs.getString("note"),rs.getString("actor"),rs.getObject("created_at",LocalDateTime.class),
                    rs.getString("status"),productIds);
            },orderNo);
    }
    private void createStopRequest(long orderNo,String initiator,String reasonType,String reasonCode,String note,
            List<Long> productIds,Authentication auth) {
        db.update("INSERT INTO workshop_stop_requests(order_no,initiator,reason_type,reason_code,note,actor) VALUES(?,?,?,?,?,?)",
            orderNo,initiator,reasonType,reasonCode==null?"":reasonCode,note==null?"":note.trim(),auth.getName());
        long requestId=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        for(long productId:productIds)
            db.update("INSERT INTO workshop_stop_request_products(request_id,product_id) VALUES(?,?)",requestId,productId);
    }
    private boolean manager(Authentication auth) {
        if(auth==null || !auth.isAuthenticated()) return false;
        return users.findByUsername(auth.getName()).map(u->u.getRoles().stream()
                .anyMatch(r->Set.of("ROLE_ADMIN","ROLE_SELLER","ROLE_MANAGER","ROLE_LEVEL2").contains(r.getName()))).orElse(false);
    }
    private List<Event> events(long pid) {
        return db.query("SELECT revision,action,actor,note,created_at,snapshot FROM product_production_events WHERE order_product_id=? ORDER BY revision DESC",
            (rs,n)->new Event(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getObject(5,LocalDateTime.class),decode(rs.getString(6))),pid);
    }
    private Product locked(long id,long pid,long revision,Authentication auth) {
        if(!foreman(auth)) throw new PreviewException(HttpStatus.FORBIDDEN,"FOREMAN_REQUIRED","Дія доступна майстру або адміністратору");
        if(db.queryForList("SELECT OrderNo FROM orders WHERE OrderNo=? FOR UPDATE",Long.class,id).isEmpty()) throw conflict("Замовлення не знайдено");
        var v=view(id,auth);
        if(v.revision()!=revision) throw conflict("Дані змінилися. Оновіть картку перед повторною дією");
        boolean workshopMode=Boolean.TRUE.equals(db.queryForObject("SELECT workshop_mode FROM orders WHERE OrderNo=?",Boolean.class,id));
        if(Set.of(5,10).contains(v.status()) && !workshopMode) throw conflict("Виконання замовлення припинено");
        if(Boolean.TRUE.equals(db.queryForObject("SELECT production_finalized FROM orders WHERE OrderNo=?",Boolean.class,id)))
            throw conflict("Витрати замовлення вже підтверджені");
        if(db.queryForObject("SELECT COUNT(*) FROM invoice_orders io WHERE io.order_no=? AND NOT EXISTS(SELECT 1 FROM invoice_products ip WHERE ip.invoice_id=io.invoice_id)",Long.class,id)>0)
            throw conflict("Для замовлення вже оформлено рахунок. Потрібне окреме узгодження");
        var product=v.products().stream().filter(p->p.id()==pid).findFirst().orElseThrow(()->conflict("Виріб не належить цьому замовленню або вже неактивний"));
        if(product.rework()!=null && product.rework().get("active")!=null) throw conflict("Відкрито доопрацювання. Використайте окрему форму додаткових витрат");
        if(product.confirmed()) throw conflict("Виріб завершено. Підтверджений розрахунок захищено від змін");
        // Take ownership from the order-level API within the same transaction.
        db.update("UPDATE orders SET workshop_mode=1 WHERE OrderNo=?",id);
        return product;
    }
    public View transition(long id,long pid,Transition r,Authentication auth) {
        var p=locked(id,pid,r.expectedRevision(),auth);
        if(!WorkshopRules.transition(p.state(),r.state())) throw conflict("Недопустимий перехід стану виробу");
        if(WorkshopRules.needsReason(p.state(),r.state()) && (r.note()==null || r.note().isBlank())) throw conflict("Вкажіть причину призупинення або відновлення");
        if(r.state()==State.IN_PROGRESS)commercial.requireReady(pid);
        if(r.state()==State.STOPPED) {
            var parts=db.queryForList("SELECT part_no FROM material_reservations WHERE order_product_id=? AND active=1",Long.class,pid);
            reservations.lockParts(parts);
            reservations.releaseProduct(pid,auth.getName());
            for(long part:parts) reservations.refillPart(part,auth.getName());
        }
        db.update("UPDATE order_products SET production_state=? WHERE id=?",r.state().name(),pid);
        if(r.state()==State.ACCEPTED) db.update("UPDATE order_products SET current_location='WORKSHOP',assigned_master=?,accepted_at=CURRENT_TIMESTAMP(6) WHERE id=?",auth.getName(),pid);
        // Stopping a product that never entered the workshop must not falsely record it as accepted by a master.
        if(p.state()!=State.WAITING || r.state()!=State.STOPPED)
            db.update("UPDATE order_products SET assigned_master=COALESCE(assigned_master,?),accepted_at=COALESCE(accepted_at,CURRENT_TIMESTAMP(6)) WHERE id=?",auth.getName(),pid);
        audit(id,pid,"STATE_"+r.state(),r.note(),auth);
        if(r.state()==State.STOPPED) createStopRequest(id,"WORKSHOP","WORKSHOP_UNABLE","",r.note(),List.of(pid),auth);
        aggregate(id);
        return view(id,auth);
    }
    public View save(long id,long pid,Correction r,Authentication auth) {
        var p=locked(id,pid,r.expectedRevision(),auth);
        if(!WorkshopRules.editable(p.state())) throw conflict("Обмір і витрати доступні після приймання, до завершення, без призупинення");
        var submitted=new HashMap<Long,ProductionService.Actual>();
        for(var a:r.lines()) if(submitted.put(a.itemNo(),a)!=null) throw conflict("Дубль позиції");
        if(submitted.size()!=p.lines().size()) throw conflict("Заповніть усі позиції цього виробу");
        for(var line:p.lines()) {
            var a=submitted.get(line.itemNo());
            if(a==null || a.quantity()==null || a.quantity().signum()<0) throw conflict("Некоректна фактична витрата");
            if((a.widthMm()==null)!=(a.heightMm()==null)) throw conflict("Вкажіть обидва розміри позиції або залиште обидва порожніми");
            if("PIECE".equals(line.unit()) && a.quantity().stripTrailingZeros().scale()>0) throw conflict("Штучні позиції потребують цілої кількості");
            if(line.price()==null || line.price().signum()<0) throw conflict("Не задана коректна ціна позиції");
            db.update("UPDATE items SET actual_consumption=?,actual_width_mm=?,actual_height_mm=?,actual_amount=? WHERE OrderNo=? AND ItemNo=? AND order_product_id=?",
                a.quantity(),a.widthMm(),a.heightMm(),ProductionRules.amount(a.quantity(),line.price()),id,line.itemNo(),pid);
        }
        // Actual measurements replace the product's remaining demand, not physical stock.
        var demand=new TreeMap<Long,BigDecimal>();
        for(var line:p.lines())if(line.material())demand.merge(line.partNo(),submitted.get(line.itemNo()).quantity(),BigDecimal::add);
        var partIds=new TreeSet<>(db.queryForList("SELECT part_no FROM material_reservations WHERE order_product_id=? AND active=1",Long.class,pid));
        partIds.addAll(demand.keySet());reservations.lockParts(partIds);
        for(long part:partIds)reservations.productionDemand(pid,part,demand.getOrDefault(part,BigDecimal.ZERO),auth.getName());
        for(long part:partIds)reservations.refillPart(part,auth.getName());
        db.update("UPDATE order_products SET measured_width_mm=?,measured_height_mm=?,workshop_note=?,assigned_master=COALESCE(assigned_master,?),accepted_at=COALESCE(accepted_at,CURRENT_TIMESTAMP(6)) WHERE id=?",
            r.widthMm(),r.heightMm(),r.note(),auth.getName(),pid);
        commercial.measured(pid,auth.getName(),r.note());
        audit(id,pid,"CORRECTION",r.note(),auth);
        aggregate(id);
        return view(id,auth);
    }
    public record StopOrderRequest(@Positive long expectedRevision,@NotBlank @Size(max=2000) String note,
            @Size(max=60) String reasonCode) {}
    public View initiateClientStop(long id,StopOrderRequest request,Authentication auth) {
        if(!manager(auth)) throw new PreviewException(HttpStatus.FORBIDDEN,"MANAGER_REQUIRED","Ініціювати відмову клієнта може менеджер або адміністратор");
        return stopOrderInternal(id,request,auth,"MANAGER","CLIENT_REFUSAL",request.reasonCode());
    }
    public View stopOrder(long id,StopOrderRequest request,Authentication auth) {
        if(!foreman(auth)) throw new PreviewException(HttpStatus.FORBIDDEN,"FOREMAN_REQUIRED","Дія доступна майстру або адміністратору");
        return stopOrderInternal(id,request,auth,"WORKSHOP","WORKSHOP_UNABLE","");
    }
    private View stopOrderInternal(long id,StopOrderRequest request,Authentication auth,String initiator,String reasonType,String reasonCode) {
        if(db.queryForList("SELECT OrderNo FROM orders WHERE OrderNo=? FOR UPDATE",Long.class,id).isEmpty())
            throw conflict("Замовлення не знайдено");
        var v=view(id,auth);
        if(v.revision()!=request.expectedRevision()) throw conflict("Дані змінилися. Оновіть картку перед повторною дією");
        boolean workshopMode=Boolean.TRUE.equals(db.queryForObject("SELECT workshop_mode FROM orders WHERE OrderNo=?",Boolean.class,id));
        if((Set.of(5,10).contains(v.status()) && !workshopMode) || Boolean.TRUE.equals(db.queryForObject(
                "SELECT production_finalized FROM orders WHERE OrderNo=?",Boolean.class,id)))
            throw conflict("Виконання замовлення вже остаточно припинено або завершено");
        if(db.queryForObject("SELECT COUNT(*) FROM invoice_orders io WHERE io.order_no=? AND NOT EXISTS(SELECT 1 FROM invoice_products ip WHERE ip.invoice_id=io.invoice_id)",Long.class,id)>0)
            throw conflict("Для замовлення вже оформлено рахунок. Потрібне окреме узгодження");
        var targets=v.products().stream().filter(p->!p.confirmed() && p.state()!=State.STOPPED).toList();
        if(targets.isEmpty()) throw conflict("Немає незавершених виробів, які можна припинити");
        db.update("UPDATE orders SET workshop_mode=1 WHERE OrderNo=?",id);
        for(var product:targets) {
            if(product.rework()!=null && product.rework().get("active")!=null)
                throw conflict("Спочатку завершіть або узгодьте відкрите доопрацювання виробу "+product.id());
            var parts=db.queryForList("SELECT part_no FROM material_reservations WHERE order_product_id=? AND active=1",Long.class,product.id());
            reservations.lockParts(parts);
            reservations.releaseProduct(product.id(),auth.getName());
            for(long part:parts) reservations.refillPart(part,auth.getName());
            db.update("UPDATE order_products SET production_state='STOPPED' WHERE id=?",product.id());
            audit(id,product.id(),"STATE_STOPPED",request.note().trim(),auth);
        }
        createStopRequest(id,initiator,reasonType,reasonCode,request.note(),targets.stream().map(Product::id).toList(),auth);
        aggregate(id);
        return view(id,auth);
    }
    public View settleStoppedMaterials(long id,long pid,MaterialSettlementRequest request,Authentication auth) {
        var p=locked(id,pid,request.expectedRevision(),auth);
        if(p.state()!=State.STOPPED) throw conflict("Матеріали можна врегулювати лише після припинення виробу");
        if(p.materialSettled()) throw conflict("Матеріали цього виробу вже врегульовано");
        var expectedParts=new TreeSet<Long>();
        for(var line:p.lines()) if(line.material()) expectedParts.add(line.partNo());
        var submitted=new TreeMap<Long,MaterialSettlementLine>();
        for(var line:request.lines()) {
            if(submitted.put(line.partNo(),line)!=null) throw conflict("Матеріал повторено у формі врегулювання");
            WorkshopMaterialSettlementMath.validate(line.taken(),line.used(),line.returned(),line.scrapped());
        }
        if(!submitted.keySet().equals(expectedParts))
            throw conflict("Потрібно вказати фактичні кількості для кожного матеріалу виробу");
        reservations.lockParts(expectedParts);
        for(long part:expectedParts) {
            var line=submitted.get(part);
            var stock=db.queryForObject("SELECT CAST(OnHand AS DECIMAL(24,6)) FROM parts WHERE PartNo=? FOR UPDATE",BigDecimal.class,part);
            var other=db.queryForObject("SELECT COALESCE(SUM(reserved),0) FROM material_reservations WHERE part_no=? AND active=1 AND order_product_id<>?",BigDecimal.class,part,pid);
            var debit=WorkshopMaterialSettlementMath.stockDebit(line.used(),line.scrapped());
            if(!ProductionRules.canConsume(stock,other,line.taken()))
                throw conflict("Фактично взята кількість матеріалу "+part+" перевищує доступний фізичний залишок");
            if(!ProductionRules.canConsume(stock,other,debit))
                throw conflict("Недостатньо вільного залишку матеріалу "+part+" для списання використаного та непридатного");
        }
        for(long part:expectedParts) {
            var line=submitted.get(part);
            var debit=WorkshopMaterialSettlementMath.stockDebit(line.used(),line.scrapped());
            long itemNo=p.lines().stream().filter(l->l.material() && l.partNo()==part).mapToLong(ProductionService.Line::itemNo).min().orElseThrow();
            if(debit.signum()>0) {
                var before=db.queryForObject("SELECT CAST(OnHand AS DECIMAL(24,6)) FROM parts WHERE PartNo=? FOR UPDATE",BigDecimal.class,part);
                var after=before.subtract(debit);
                db.update("UPDATE parts SET OnHand=? WHERE PartNo=?",after,part);
                db.update("INSERT INTO inventory_movements(order_no,item_no,part_no,quantity_delta,stock_before,stock_after,actor) VALUES(?,?,?,?,?,?,?)",
                    id,itemNo,part,debit.negate(),before,after,auth.getName());
                ConsumptionCost.capture(db,id,itemNo);
            }
            // Reconcile item-level actual consumption with the final aggregate for this material.
            // One row carries the aggregate when the same stock part is used by several item lines.
            db.update("UPDATE items SET actual_consumption=0 WHERE OrderNo=? AND order_product_id=? AND PartNo=?",id,pid,part);
            db.update("UPDATE items SET actual_consumption=? WHERE OrderNo=? AND order_product_id=? AND ItemNo=?",debit,id,pid,itemNo);
            db.update("INSERT INTO product_stop_material_settlements(product_id,part_no,taken,used,returned,scrapped,note,actor) VALUES(?,?,?,?,?,?,?,?)",
                pid,part,line.taken(),line.used(),line.returned(),line.scrapped(),line.note()==null?"":line.note().trim(),auth.getName());
        }
        audit(id,pid,"MATERIAL_SETTLEMENT","Зафіксовано фактичне використання, повернення та списання матеріалів",auth);
        for(long part:expectedParts) reservations.refillPart(part,auth.getName());
        aggregate(id);
        return view(id,auth);
    }
    private boolean materialSettled(long pid,List<ProductionService.Line> lines) {
        var parts=lines.stream().filter(ProductionService.Line::material).map(ProductionService.Line::partNo).distinct().toList();
        if(parts.isEmpty()) return true;
        return db.queryForObject("SELECT COUNT(DISTINCT part_no) FROM product_stop_material_settlements WHERE product_id=?",Long.class,pid)==parts.size();
    }
    private List<MaterialSettlement> materialSettlements(long pid) {
        return db.query("SELECT part_no,taken,used,returned,scrapped,note,actor,created_at FROM product_stop_material_settlements WHERE product_id=? ORDER BY part_no",
            (rs,n)->new MaterialSettlement(rs.getLong(1),rs.getBigDecimal(2),rs.getBigDecimal(3),rs.getBigDecimal(4),
                rs.getBigDecimal(5),rs.getString(6),rs.getString(7),rs.getObject(8,LocalDateTime.class)),pid);
    }

    private boolean financeOperator(Authentication auth) {
        if(auth==null || !auth.isAuthenticated()) return false;
        return users.findByUsername(auth.getName()).map(u->u.getRoles().stream()
                .anyMatch(r->Set.of("ROLE_ADMIN","ROLE_COUNTER","ROLE_ACCOUNTANT","ROLE_BOOKKEEPER").contains(r.getName()))).orElse(false);
    }
    private void requireFinanceOperator(Authentication auth) {
        if(!financeOperator(auth)) throw new PreviewException(HttpStatus.FORBIDDEN,"FINANCE_SETTLEMENT_REQUIRED",
                "Фінансове врегулювання доступне адміністратору або касиру");
    }
    private BigDecimal availableAdvance(long customerId) {
        return db.queryForObject("SELECT COALESCE(SUM(ct.amount),0) FROM customer_transactions ct WHERE ct.customer_id=? AND ct.active=1 AND (ct.type IN ('ADVANCE','ADVANCE_ALLOCATION') OR (ct.type='REFUND' AND EXISTS(SELECT 1 FROM customer_transactions parent WHERE parent.id=ct.parent_transaction_id AND parent.customer_id=ct.customer_id AND parent.type='ADVANCE')))",
                BigDecimal.class,customerId);
    }
    private BigDecimal retainedAdvance(long orderNo,long excludeProductId) {
        return db.queryForObject("SELECT COALESCE(SUM(fs.amount),0) FROM product_stop_financial_settlements fs JOIN order_products p ON p.id=fs.product_id WHERE p.order_no=? AND p.id<>? AND fs.decision='KEEP_ADVANCE'",
                BigDecimal.class,orderNo,excludeProductId);
    }
    private boolean hasFinancialSourcesForOrder(long customerId,long orderNo) {
        Long count=db.queryForObject("""
            SELECT COUNT(*) FROM (
                SELECT ct.id
                  FROM customer_transactions ct
                 WHERE ct.customer_id=? AND ct.type='ADVANCE' AND ct.active=1 AND ct.amount>0
                   AND ct.amount > COALESCE((SELECT SUM(-r.amount) FROM customer_transactions r
                                             WHERE r.parent_transaction_id=ct.id AND r.type='REFUND' AND r.active=1),0)
                               + COALESCE((SELECT SUM(-x.amount) FROM customer_transactions x
                                           WHERE x.parent_transaction_id=ct.id AND x.type='ADVANCE_ALLOCATION' AND x.active=1),0)
                UNION ALL
                SELECT ct.id
                  FROM customer_transactions ct
                 WHERE ct.customer_id=? AND ct.active=1
                   AND ct.type IN ('PAYMENT','ADVANCE_ALLOCATION')
                   AND ct.invoice_id IN (SELECT io.invoice_id FROM invoice_orders io WHERE io.order_no=?)
            ) sources
            """,Long.class,customerId,customerId,orderNo);
        return count!=null && count>0;
    }

    private BigDecimal invoiceSourceShare(long orderNo,long productId,long invoiceId,BigDecimal sourceAmount) {
        var rows=db.queryForList("""
            SELECT io.amount AS orderAmount,
                   (SELECT COALESCE(SUM(x.amount),0) FROM invoice_orders x WHERE x.invoice_id=io.invoice_id) AS invoiceOrdersTotal,
                   op.total AS productAmount,
                   (SELECT COALESCE(SUM(x.total),0) FROM order_products x WHERE x.order_no=io.order_no AND x.active=1) AS orderProductsTotal,
                   (SELECT COUNT(*) FROM order_products x WHERE x.order_no=io.order_no AND x.active=1) AS productCount,
                   (SELECT COUNT(*) FROM invoice_orders x WHERE x.invoice_id=io.invoice_id) AS orderCount
              FROM invoice_orders io JOIN order_products op ON op.order_no=io.order_no AND op.id=?
             WHERE io.invoice_id=? AND io.order_no=? AND op.active=1
            """,productId,invoiceId,orderNo);
        if(rows.size()!=1)throw conflict("Не вдалося визначити частку оплати для виробу в рахунку");
        var row=rows.get(0);
        BigDecimal orderAmount=(BigDecimal)row.get("orderAmount");
        BigDecimal invoiceTotal=(BigDecimal)row.get("invoiceOrdersTotal");
        BigDecimal productAmount=(BigDecimal)row.get("productAmount");
        BigDecimal productsTotal=(BigDecimal)row.get("orderProductsTotal");
        long productCount=((Number)row.get("productCount")).longValue();
        long orderCount=((Number)row.get("orderCount")).longValue();
        if(invoiceTotal.signum()<=0 && orderCount==1)invoiceTotal=orderAmount;
        if((productsTotal==null || productsTotal.signum()<=0) && productCount==1) {
            productsTotal=BigDecimal.ONE; productAmount=BigDecimal.ONE;
        }
        if(invoiceTotal==null || invoiceTotal.signum()<=0 || productsTotal==null || productsTotal.signum()<=0
                || orderAmount==null || productAmount==null || productAmount.signum()<0)
            throw conflict("Не вдалося розподілити оплату рахунку між виробами. Потрібна перевірка складу рахунку");
        return WorkshopFinancialSettlementRules.invoiceProductShare(sourceAmount,orderAmount,invoiceTotal,productAmount,productsTotal);
    }

    private List<Map<String,Object>> advanceSources(long customerId,long orderNo,long productId,BigDecimal availableForSettlement) {
        var rows=db.queryForList("""
            SELECT ct.id AS sourceTransactionId,ct.type AS sourceType,ct.invoice_id AS invoiceId,
                   CASE WHEN ct.type='ADVANCE_ALLOCATION' THEN ABS(ct.amount) ELSE ct.amount END AS originalAmount,
                   ct.created_at AS createdAt,le.cash_account_id AS cashAccountId,
                   a.name AS accountName,a.kind AS accountKind,
                   COALESCE(JSON_UNQUOTE(JSON_EXTRACT(pr.payload,'$.paymentInstrument')),'') AS paymentInstrument,
                   po.status AS originalPrroStatus,po.fiscal_document_id AS originalFiscalDocumentId,
                   COALESCE((SELECT SUM(-r.amount) FROM customer_transactions r WHERE r.parent_transaction_id=ct.id AND r.type='REFUND' AND r.active=1),0) AS refundedAmount,
                   COALESCE((SELECT SUM(fs.amount) FROM product_stop_financial_settlements fs
                             WHERE fs.source_transaction_id=ct.id AND fs.product_id<>?
                               AND fs.decision IN ('KEEP_ADVANCE','KEEP_PAYMENT')),0) AS reservedAmount,
                   i.invoice_no AS invoiceNo
              FROM customer_transactions ct
              JOIN customer_transactions original_source
                   ON original_source.id=CASE WHEN ct.type='ADVANCE_ALLOCATION' THEN ct.parent_transaction_id ELSE ct.id END
              JOIN ledger_entries le ON le.customer_tx_id=original_source.id AND le.direction='IN'
                   AND le.category=CASE WHEN original_source.type='ADVANCE' THEN 'CUSTOMER_ADVANCE' ELSE 'PAYMENT_RECEIVED' END
                   AND le.cash_account_id IS NOT NULL
              JOIN cash_accounts a ON a.id=le.cash_account_id
              LEFT JOIN invoices i ON i.id=ct.invoice_id
              LEFT JOIN customer_payment_requests pr ON JSON_CONTAINS(pr.result,JSON_OBJECT('id',original_source.id,'type',original_source.type))
              LEFT JOIN prro_payment_operation_links pl ON pl.payment_request_key=pr.request_key
              LEFT JOIN prro_operations po ON po.id=pl.operation_id
             WHERE ct.customer_id=? AND ct.type IN ('ADVANCE','PAYMENT','ADVANCE_ALLOCATION') AND ct.active=1
               AND (ct.type='ADVANCE' OR (ct.type='ADVANCE_ALLOCATION' AND ct.parent_transaction_id IS NOT NULL AND ct.invoice_id IN (SELECT io.invoice_id FROM invoice_orders io WHERE io.order_no=?))
                    OR (ct.type='PAYMENT' AND ct.invoice_id IN (SELECT io.invoice_id FROM invoice_orders io WHERE io.order_no=?)))
               AND NOT EXISTS (SELECT 1 FROM product_stop_financial_settlements done WHERE done.product_id=? AND done.source_transaction_id=ct.id)
             ORDER BY ct.created_at DESC,ct.id DESC
            """,productId,customerId,orderNo,orderNo,productId);
        for(var row:rows) {
            BigDecimal original=(BigDecimal)row.get("originalAmount"), refunded=(BigDecimal)row.get("refundedAmount");
            String type=String.valueOf(row.get("sourceType")), kind=String.valueOf(row.get("accountKind"));
            BigDecimal remaining=original.subtract(refunded).max(BigDecimal.ZERO);
            BigDecimal max;
            if("ADVANCE".equals(type))max=WorkshopFinancialSettlementRules.maxSettlementAmount(original,refunded,availableForSettlement,BigDecimal.ZERO);
            else {
                BigDecimal reserved=(BigDecimal)row.get("reservedAmount");
                max=invoiceSourceShare(orderNo,productId,((Number)row.get("invoiceId")).longValue(),original)
                        .min(remaining.subtract(reserved).max(BigDecimal.ZERO));
            }
            String instrument=String.valueOf(row.get("paymentInstrument"));
            boolean requires=WorkshopFinancialSettlementRules.requiresPrro(kind,instrument);
            row.put("remainingAmount",remaining); row.put("maxSettlementAmount",max); row.put("requiresPrro",requires);
            row.put("requiresPaymentInstrument","BANK".equals(kind)&&instrument.isBlank());
            row.put("canRefund",max.signum()>0&&(!requires||"FISCALIZED".equals(row.get("originalPrroStatus"))));
            if(row.get("originalPrroStatus")==null)row.put("originalPrroStatus","NOT_PREPARED");
            row.put("documentLabel","ADVANCE".equals(type)?"Аванс клієнта":"Оплата рахунку №"+row.get("invoiceNo"));
        }
        rows.removeIf(row -> ((BigDecimal)row.get("maxSettlementAmount")).signum()<=0);
        return rows;
    }
    public Map<String,Object> stopFinanceOptions(long orderNo,long productId,Authentication auth) {
        requireFinanceOperator(auth);
        var order=db.queryForMap("SELECT CustNo AS customerId FROM orders WHERE OrderNo=?",orderNo);
        var product=db.queryForMap("SELECT production_state FROM order_products WHERE id=? AND order_no=? AND active=1",productId,orderNo);
        if(!"STOPPED".equals(product.get("production_state")))throw conflict("Фінансове врегулювання доступне лише після припинення виробу");
        var lines=production.view(orderNo,auth).lines().stream().filter(l->l.productId()==productId&&l.material()).toList();
        if(!materialSettled(productId,lines))throw conflict("Спочатку завершіть матеріальне врегулювання виробу");
        if(financialSettled(productId))throw conflict("Фінансове врегулювання цього виробу вже завершено");
        long customerId=((Number)order.get("customerId")).longValue();
        BigDecimal available=availableAdvance(customerId),retained=retainedAdvance(orderNo,productId);
        BigDecimal availableForSettlement=available.subtract(retained).max(BigDecimal.ZERO);
        var sources=advanceSources(customerId,orderNo,productId,availableForSettlement);
        Long unlinkedAllocations=db.queryForObject("""
            SELECT COUNT(*) FROM customer_transactions a
             WHERE a.customer_id=? AND a.type='ADVANCE_ALLOCATION' AND a.active=1
               AND a.parent_transaction_id IS NULL
               AND a.invoice_id IN (SELECT io.invoice_id FROM invoice_orders io WHERE io.order_no=?)
            """,Long.class,customerId,orderNo);
        boolean hasPrior=db.queryForObject("SELECT COUNT(*) FROM product_stop_financial_settlements WHERE product_id=?",Long.class,productId)>0;
        boolean hasAnySources=hasFinancialSourcesForOrder(customerId,orderNo);
        var result=new LinkedHashMap<String,Object>();
        result.put("orderNo",orderNo); result.put("productId",productId); result.put("customerId",customerId);
        result.put("availableAdvance",available); result.put("alreadyRetainedForOtherProducts",retained);
        result.put("availableForSettlement",availableForSettlement); result.put("sources",sources);
        result.put("hasPriorSettlements",hasPrior); result.put("hasAnySources",hasAnySources);
        result.put("unlinkedAdvanceAllocations",unlinkedAllocations);
        result.put("canRecordNoPayment",sources.isEmpty()&&!hasPrior&&!hasAnySources&&unlinkedAllocations==0);
        result.put("cashRefundAccounts",cash.refundAccountOptions(auth,true));
        result.put("nonCashRefundAccounts",cash.refundAccountOptions(auth,false));
        return result;
    }

    public List<Map<String,Object>> pendingStopRequests(Authentication auth) {
        requireFinanceOperator(auth);
        var rows=db.queryForList("SELECT id,order_no,initiator,reason_type,reason_code,note,actor,created_at,status FROM workshop_stop_requests WHERE status='PENDING_SETTLEMENT' ORDER BY created_at,id");
        var visible=new ArrayList<Map<String,Object>>();
        var user=users.findByUsername(auth.getName()).orElseThrow(()->
                new PreviewException(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Користувача не знайдено"));
        boolean administrator=user.getRoles().stream().anyMatch(r->"ROLE_ADMIN".equals(r.getName()));
        var allowedBranches=user.getAllowedBranches().stream().map(b->b.getName()).collect(java.util.stream.Collectors.toSet());
        for(var row:rows) {
            long orderNo=((Number)row.get("order_no")).longValue();
            if(!administrator) {
                String branchName=db.queryForObject("SELECT b.BranchName FROM orders o JOIN branches b ON b.BranchNo=o.BranchNo WHERE o.OrderNo=?",String.class,orderNo);
                if(!allowedBranches.contains(branchName)) continue;
            }
            long requestId=((Number)row.get("id")).longValue();
            row.put("productIds",db.queryForList("SELECT product_id FROM workshop_stop_request_products WHERE request_id=? ORDER BY product_id",Long.class,requestId));
            row.put("products",db.queryForList("SELECT p.id,p.client_product_id,p.production_state,COALESCE(ms.material_done,0) AS materialSettled,COALESCE(fs.financial_done,0) AS financialSettled FROM workshop_stop_request_products rp JOIN order_products p ON p.id=rp.product_id LEFT JOIN (SELECT product_id,1 AS material_done FROM product_stop_material_settlements GROUP BY product_id) ms ON ms.product_id=p.id LEFT JOIN (SELECT product_id,CASE WHEN COUNT(*)>0 AND MIN(CASE WHEN decision IN ('KEEP_ADVANCE','KEEP_PAYMENT','NO_PAYMENT') OR (decision='REFUND' AND (requires_prro=0 OR prro_status='FISCALIZED')) THEN 1 ELSE 0 END)=1 THEN 1 ELSE 0 END AS financial_done FROM product_stop_financial_settlements GROUP BY product_id) fs ON fs.product_id=p.id WHERE rp.request_id=? ORDER BY p.id",requestId));
            visible.add(row);
        }
        return visible;
    }
    public View settleStoppedFinance(long orderNo,long productId,StopFinancialRequest request,Authentication auth) {
        requireFinanceOperator(auth);
        if(db.queryForList("SELECT OrderNo FROM orders WHERE OrderNo=? FOR UPDATE",Long.class,orderNo).isEmpty())throw conflict("Замовлення не знайдено");
        var v=view(orderNo,auth);
        if(v.revision()!=request.expectedRevision())throw conflict("Дані змінилися. Оновіть картку перед повторною дією");
        var p=v.products().stream().filter(item->item.id()==productId).findFirst().orElseThrow(()->conflict("Виріб не належить цьому замовленню"));
        if(p.state()!=State.STOPPED)throw conflict("Фінансове врегулювання доступне лише після припинення виробу");
        if(!p.materialSettled())throw conflict("Спочатку завершіть матеріальне врегулювання виробу");
        if(p.financialSettled())throw conflict("Фінансове врегулювання цього виробу вже завершено");
        long customerId=db.queryForObject("SELECT CustNo FROM orders WHERE OrderNo=?",Long.class,orderNo);
        db.queryForObject("SELECT CustNo FROM customer WHERE CustNo=? FOR UPDATE",Long.class,customerId);
        if(request.decision()==FinancialDecision.NO_PAYMENT) {
            if(request.sourceTransactionId()!=null||request.amount().signum()!=0)throw conflict("Для рішення «Надходжень не було» не можна передавати джерело або суму");
            if(db.queryForObject("SELECT COUNT(*) FROM product_stop_financial_settlements WHERE product_id=?",Long.class,productId)>0)throw conflict("Для виробу вже є фінансові записи");
            var found=advanceSources(customerId,orderNo,productId,availableAdvance(customerId).subtract(retainedAdvance(orderNo,productId)).max(BigDecimal.ZERO));
            if(!found.isEmpty() || hasFinancialSourcesForOrder(customerId,orderNo)
                || db.queryForObject("SELECT COUNT(*) FROM customer_transactions a WHERE a.customer_id=? AND a.type='ADVANCE_ALLOCATION' AND a.active=1 AND a.parent_transaction_id IS NULL AND a.invoice_id IN (SELECT io.invoice_id FROM invoice_orders io WHERE io.order_no=?)",Long.class,customerId,orderNo)>0)
                throw conflict("Знайдено надходження або історичні зарахування авансу без джерела. Потрібна звірка перед підтвердженням відсутності коштів");
            db.update("""
                INSERT INTO product_stop_financial_settlements
                  (product_id,source_transaction_id,source_type,invoice_id,decision,amount,reason_code,note,refund_transaction_id,
                   cash_account_id,refund_cash_account_id,payment_instrument,requires_prro,prro_status,actor)
                VALUES(?,NULL,'NONE',NULL,'NO_PAYMENT',0,?,?,NULL,NULL,NULL,NULL,FALSE,'NOT_REQUIRED',?)
                """,productId,request.reasonCode(),request.note()==null?"":request.note().trim(),auth.getName());
            audit(orderNo,productId,"FINANCIAL_SETTLEMENT","Підтверджено відсутність надходжень коштів",auth);
            aggregate(orderNo); return view(orderNo,auth);
        }
        if(request.sourceTransactionId()==null||request.amount().signum()<=0)throw conflict("Оберіть конкретне джерело надходження та суму");
        if(db.queryForObject("SELECT COUNT(*) FROM product_stop_financial_settlements WHERE product_id=? AND source_transaction_id=?",Long.class,productId,request.sourceTransactionId())>0)
            throw conflict("Це джерело вже врегульовано для цього виробу");
        var rows=db.queryForList("""
            SELECT ct.id,ct.customer_id,ct.branch_id,
                   CASE WHEN ct.type='ADVANCE_ALLOCATION' THEN ABS(ct.amount) ELSE ct.amount END AS amount,
                   ct.type,ct.invoice_id,ct.active,le.cash_account_id,
                   a.kind AS account_kind,COALESCE(JSON_UNQUOTE(JSON_EXTRACT(pr.payload,'$.paymentInstrument')),'') AS payment_instrument,
                   po.status AS original_prro_status,
                   COALESCE((SELECT SUM(fs.amount) FROM product_stop_financial_settlements fs
                             WHERE fs.source_transaction_id=ct.id AND fs.product_id<>?
                               AND fs.decision IN ('KEEP_ADVANCE','KEEP_PAYMENT')),0) AS reserved_amount
              FROM customer_transactions ct
              JOIN customer_transactions original_source
                   ON original_source.id=CASE WHEN ct.type='ADVANCE_ALLOCATION' THEN ct.parent_transaction_id ELSE ct.id END
              JOIN ledger_entries le ON le.customer_tx_id=original_source.id AND le.direction='IN'
                   AND le.category=CASE WHEN original_source.type='ADVANCE' THEN 'CUSTOMER_ADVANCE' ELSE 'PAYMENT_RECEIVED' END AND le.cash_account_id IS NOT NULL
              JOIN cash_accounts a ON a.id=le.cash_account_id
              LEFT JOIN customer_payment_requests pr ON JSON_CONTAINS(pr.result,JSON_OBJECT('id',original_source.id,'type',original_source.type))
              LEFT JOIN prro_payment_operation_links pl ON pl.payment_request_key=pr.request_key
              LEFT JOIN prro_operations po ON po.id=pl.operation_id
             WHERE ct.id=? AND ct.customer_id=? AND ct.type IN ('ADVANCE','PAYMENT','ADVANCE_ALLOCATION') AND ct.active=1
               AND (ct.type<>'ADVANCE_ALLOCATION' OR ct.parent_transaction_id IS NOT NULL) FOR UPDATE
            """,productId,request.sourceTransactionId(),customerId);
        if(rows.size()!=1)throw conflict("Не вдалося однозначно визначити початкове надходження");
        var source=rows.get(0); String sourceType=String.valueOf(source.get("type"));
        if(request.decision()==FinancialDecision.KEEP_ADVANCE&&!"ADVANCE".equals(sourceType))throw conflict("Рішення «Залишити аванс» доступне лише для авансового надходження");
        if(request.decision()==FinancialDecision.KEEP_PAYMENT&&!Set.of("PAYMENT","ADVANCE_ALLOCATION").contains(sourceType))throw conflict("Рішення «Залишити оплату» доступне лише для оплати рахунку або зарахованого авансу");
        Long invoiceId=source.get("invoice_id")==null?null:((Number)source.get("invoice_id")).longValue();
        if(Set.of("PAYMENT","ADVANCE_ALLOCATION").contains(sourceType)&&(invoiceId==null||db.queryForObject("SELECT COUNT(*) FROM invoice_orders WHERE invoice_id=? AND order_no=?",Long.class,invoiceId,orderNo)==0))
            throw conflict("Оплата рахунку не належить цьому замовленню");
        BigDecimal refunded=db.queryForObject("SELECT COALESCE(SUM(-amount),0) FROM customer_transactions WHERE parent_transaction_id=? AND type='REFUND' AND active=1",BigDecimal.class,request.sourceTransactionId());
        BigDecimal sourceAmount=(BigDecimal)source.get("amount");
        BigDecimal sourceRemaining=sourceAmount.subtract(refunded).max(BigDecimal.ZERO);
        BigDecimal max=sourceRemaining;
        if("ADVANCE".equals(sourceType))max=WorkshopFinancialSettlementRules.maxSettlementAmount(sourceAmount,refunded,availableAdvance(customerId),retainedAdvance(orderNo,productId));
        else max=invoiceSourceShare(orderNo,productId,invoiceId,sourceAmount)
                .min(sourceRemaining.subtract((BigDecimal)source.get("reserved_amount")).max(BigDecimal.ZERO));
        if(request.amount().compareTo(max)!=0)throw conflict("Потрібно врегулювати весь залишок обраного джерела: "+max+" грн. Кожне надходження врегульовується окремо");
        String instrument=String.valueOf(source.get("payment_instrument"));
        if(instrument.isBlank()&&request.paymentInstrument()!=null)instrument=request.paymentInstrument().trim();
        if("BANK".equals(source.get("account_kind"))&&String.valueOf(source.get("payment_instrument")).isBlank()) {
            if(instrument.isBlank())throw conflict("Для старого банківського надходження потрібно підтвердити фактичний засіб оплати.");
            if("BANK_TRANSFER".equals(instrument))
                throw conflict("Старий банківський платіж без збереженого IBAN-інструмента не можна вручну звільнити від ПРРО. Потрібна документальна звірка.");
        }
        boolean requiresPrro=WorkshopFinancialSettlementRules.requiresPrro(String.valueOf(source.get("account_kind")),instrument);
        String prroStatus="NOT_REQUIRED"; Long refundTransactionId=null,sourceAccount=((Number)source.get("cash_account_id")).longValue(),payoutAccount=null;
        String note=request.reasonCode()+(request.note()==null||request.note().isBlank()?"":": "+request.note().trim());
        if(request.decision()==FinancialDecision.REFUND) {
            if(request.refundCashAccountId()==null)throw conflict("Оберіть касу або банківський рахунок для виплати повернення");
            boolean cashRefund=Set.of("BRANCH_CASH","CENTRAL_CASH").contains(source.get("account_kind"));
            var payout=db.queryForList("SELECT id,kind FROM cash_accounts WHERE id=?",request.refundCashAccountId());
            if(payout.size()!=1)throw conflict("Рахунок для виплати повернення не знайдено");
            String payoutKind=String.valueOf(payout.get(0).get("kind"));
            if(cashRefund?!Set.of("BRANCH_CASH","CENTRAL_CASH").contains(payoutKind):!"BANK".equals(payoutKind))
                throw conflict(cashRefund?"Готівкове повернення потрібно провести з каси":"Безготівкове повернення потрібно провести з банківського рахунку");
            payoutAccount=request.refundCashAccountId();
            if(requiresPrro&&!"FISCALIZED".equals(source.get("original_prro_status")))throw conflict("Спочатку фіскалізуйте початкове надходження. Обхід ПРРО заборонений");
            db.update("""
                INSERT INTO customer_transactions(customer_id,branch_id,order_no,invoice_id,type,amount,parent_transaction_id,created_at,reference,note,active)
                VALUES(?,?,?,?, 'REFUND',?,?,CURRENT_TIMESTAMP(6),?,?,1)
                """,customerId,source.get("branch_id"),orderNo,invoiceId,request.amount().negate(),request.sourceTransactionId(),
                "STOP-REFUND-"+productId+"-"+request.sourceTransactionId(),note);
            refundTransactionId=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
            cash.refundCustomer(payoutAccount,request.amount(),customerId,refundTransactionId,orderNo,
                "STOP-REFUND-"+productId+"-"+request.sourceTransactionId(),note,auth,invoiceId);
            if(requiresPrro)prroStatus="PENDING";
        } else if(request.decision()!=FinancialDecision.KEEP_ADVANCE&&request.decision()!=FinancialDecision.KEEP_PAYMENT)throw conflict("Невідоме рішення фінансового врегулювання");
        db.update("""
            INSERT INTO product_stop_financial_settlements(product_id,source_transaction_id,source_type,invoice_id,decision,amount,
              reason_code,note,refund_transaction_id,cash_account_id,refund_cash_account_id,payment_instrument,requires_prro,prro_status,actor)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,productId,request.sourceTransactionId(),sourceType,invoiceId,request.decision().name(),request.amount(),
            request.reasonCode(),request.note()==null?"":request.note().trim(),refundTransactionId,sourceAccount,payoutAccount,
            instrument.isBlank()?null:instrument,requiresPrro&&request.decision()==FinancialDecision.REFUND,prroStatus,auth.getName());
        audit(orderNo,productId,"FINANCIAL_SETTLEMENT",switch(request.decision()) {
            case KEEP_ADVANCE -> "Аванс залишено на балансі клієнта";
            case KEEP_PAYMENT -> "Оплату рахунку залишено; право на виріб зберігається за клієнтом";
            case REFUND -> "Проведено повернення клієнту";
            default -> "Фінансове врегулювання";
        },auth);
        aggregate(orderNo); return view(orderNo,auth);
    }
    private boolean financialSettled(long productId) {
        Long total=db.queryForObject("SELECT COUNT(*) FROM product_stop_financial_settlements WHERE product_id=?",Long.class,productId);
        Long pending=db.queryForObject("""
            SELECT COUNT(*) FROM product_stop_financial_settlements WHERE product_id=? AND NOT (
              decision IN ('KEEP_ADVANCE','KEEP_PAYMENT','NO_PAYMENT')
              OR (decision='REFUND' AND (requires_prro=0 OR prro_status='FISCALIZED')))
            """,Long.class,productId);
        return total!=null&&total>0&&pending!=null&&pending==0;
    }
    private List<FinancialSettlement> financialSettlements(long productId) {
        return db.query("SELECT id,source_transaction_id,source_type,invoice_id,decision,amount,reason_code,note,refund_transaction_id,cash_account_id,refund_cash_account_id,requires_prro,prro_status,actor,created_at FROM product_stop_financial_settlements WHERE product_id=? ORDER BY id",
            (rs,n)->new FinancialSettlement(rs.getLong(1),rs.getObject(2)==null?null:rs.getLong(2),rs.getString(3),
                rs.getObject(4)==null?null:rs.getLong(4),rs.getString(5),rs.getBigDecimal(6),rs.getString(7),rs.getString(8),
                rs.getObject(9)==null?null:rs.getLong(9),rs.getObject(10)==null?null:rs.getLong(10),
                rs.getObject(11)==null?null:rs.getLong(11),rs.getBoolean(12),rs.getString(13),rs.getString(14),
                rs.getObject(15,LocalDateTime.class)),productId);
    }
    private FinancialSettlement financialSettlement(long productId) {
        var rows=financialSettlements(productId);
        return rows.isEmpty()?null:rows.get(0);
    }
    public void markRefundPrroStatus(long refundTransactionId,String status) {
        if(!Set.of("FISCALIZED","REJECTED","UNKNOWN_RESULT").contains(status)) throw new IllegalArgumentException("Unsupported refund PRRO status");
        var rows=db.queryForList("SELECT p.order_no FROM product_stop_financial_settlements fs JOIN order_products p ON p.id=fs.product_id WHERE fs.refund_transaction_id=? AND fs.requires_prro=1",refundTransactionId);
        if(rows.size()!=1) throw conflict("Не знайдено фінансове врегулювання для чека повернення");
        long orderNo=((Number)rows.get(0).get("order_no")).longValue();
        db.update("UPDATE product_stop_financial_settlements SET prro_status=? WHERE refund_transaction_id=? AND prro_status<>'FISCALIZED'",status,refundTransactionId);
        aggregate(orderNo);
    }
    public View complete(long id,long pid,long revision,Authentication auth) {
        var p=locked(id,pid,revision,auth);
        commercial.requireReady(pid);
        if(p.state()!=State.IN_PROGRESS) throw conflict("Завершити можна лише виріб у роботі");
        if(p.widthMm()==null || p.heightMm()==null || p.lines().isEmpty() || p.lines().stream().anyMatch(l->l.actual()==null))
            throw conflict("Збережіть обмір і фактичні витрати всіх позицій виробу");
        var total=p.lines().stream().map(l->ProductionRules.amount(l.actual(),l.price())).reduce(BigDecimal.ZERO,BigDecimal::add);
        var consumption=new TreeMap<Long,BigDecimal>();
        for(var l:p.lines()) if(l.material()) consumption.merge(l.partNo(),l.actual(),BigDecimal::add);
        var partIds=new TreeSet<>(db.queryForList("SELECT part_no FROM material_reservations WHERE order_product_id=? AND active=1",Long.class,pid));
        partIds.addAll(consumption.keySet()); reservations.lockParts(partIds);
        for(var e:consumption.entrySet()) {
            var stock=db.queryForObject("SELECT CAST(OnHand AS DECIMAL(24,6)) FROM parts WHERE PartNo=?",BigDecimal.class,e.getKey());
            // Includes reservations of sibling products in this very order.
            var other=db.queryForObject("SELECT COALESCE(SUM(reserved),0) FROM material_reservations WHERE part_no=? AND active=1 AND order_product_id<>?",BigDecimal.class,e.getKey(),pid);
            if(!ProductionRules.canConsume(stock,other,e.getValue())) throw conflict("Недостатньо вільного залишку матеріалу "+e.getKey()+". Поповніть склад або узгодьте резерви; виріб залишається у роботі");
        }
        reservations.releaseProduct(pid,auth.getName());
        for(var l:p.lines()) {
            var amount=ProductionRules.amount(l.actual(),l.price());
            if(l.material() && l.actual().signum()>0) {
                var before=db.queryForObject("SELECT CAST(OnHand AS DECIMAL(24,6)) FROM parts WHERE PartNo=?",BigDecimal.class,l.partNo());
                var after=before.subtract(l.actual());
                db.update("UPDATE parts SET OnHand=? WHERE PartNo=?",after,l.partNo());
                db.update("INSERT INTO inventory_movements(order_no,item_no,part_no,quantity_delta,stock_before,stock_after,actor) VALUES(?,?,?,?,?,?,?)",
                    id,l.itemNo(),l.partNo(),l.actual().negate(),before,after,auth.getName());
                ConsumptionCost.capture(db,id,l.itemNo());
            }
            db.update("UPDATE items SET Qty=?,Width=?,Height=?,actual_amount=?,`Sum`=? WHERE OrderNo=? AND ItemNo=? AND order_product_id=?",
                l.actual(),l.widthMm()==null?null:l.widthMm().movePointLeft(3),l.heightMm()==null?null:l.heightMm().movePointLeft(3),amount,amount,id,l.itemNo(),pid);
        }
        // Snapshot is immutable once confirmed and belongs to one entire OrderProduct, including its quantity.
        db.update("UPDATE order_products SET production_state='COMPLETED',production_confirmed=1,completed_at=CURRENT_TIMESTAMP(6),actual_total=?,confirmed_revision=production_revision+1,confirmed_calculation=? WHERE id=?",
            total,encode(new Confirmation(1,pid,p.revision()+1,p.widthMm(),p.heightMm(),p.configuration(),p.lines(),total,auth.getName())),pid);
        audit(id,pid,"COMPLETE","Підтверджено фактичні витрати та завершено виріб",auth);
        aggregate(id);
        for(long part:partIds) reservations.refillPart(part,auth.getName());
        return view(id,auth);
    }
    public record Confirmation(int schemaVersion,long productId,long revision,BigDecimal widthMm,BigDecimal heightMm,
            JsonNode configuration,List<ProductionService.Line> lines,BigDecimal total,String actor) {}
    private void aggregate(long id) {
        long remaining=db.queryForObject("SELECT COUNT(*) FROM order_products WHERE order_no=? AND active=1 AND production_confirmed=0 AND production_state<>'STOPPED'",Long.class,id);
        long pendingStopped=db.queryForObject("""
            SELECT COUNT(*) FROM order_products p
             WHERE p.order_no=? AND p.active=1 AND p.production_state='STOPPED'
               AND (
                   NOT EXISTS(SELECT 1 FROM product_stop_financial_settlements fs WHERE fs.product_id=p.id)
                   OR EXISTS(SELECT 1 FROM product_stop_financial_settlements fs
                              WHERE fs.product_id=p.id AND NOT (
                                  fs.decision IN ('KEEP_ADVANCE','KEEP_PAYMENT','NO_PAYMENT')
                                  OR (fs.decision='REFUND' AND (fs.requires_prro=0 OR fs.prro_status='FISCALIZED'))
                              ))
               )
            """,Long.class,id);
        long completed=db.queryForObject("SELECT COUNT(*) FROM order_products WHERE order_no=? AND active=1 AND production_confirmed=1",Long.class,id);
        var total=db.queryForObject("SELECT COALESCE(SUM(actual_total),0) FROM order_products WHERE order_no=? AND active=1 AND production_confirmed=1",BigDecimal.class,id);
        int orderStatus=remaining>0?2:(pendingStopped>0?10:(completed>0?3:5));
        db.update("UPDATE orders SET production_finalized=?,production_total=?,StatusOrder=CASE WHEN StatusOrder IN (1,2,3,5,10) THEN ? ELSE StatusOrder END WHERE OrderNo=?",
            remaining==0 && pendingStopped==0,total,orderStatus,id);
        if(remaining==0) db.update("UPDATE orders SET ItemsTotal=?,TotalCost=(SELECT COALESCE(SUM(COALESCE(Cost,0)*actual_consumption),0) FROM items WHERE OrderNo=?) WHERE OrderNo=?",total,id,id);
        db.update("""
            UPDATE workshop_stop_requests r SET status='COMPLETED',completed_at=CURRENT_TIMESTAMP(6)
             WHERE r.order_no=? AND r.status='PENDING_SETTLEMENT'
               AND NOT EXISTS (
                   SELECT 1 FROM workshop_stop_request_products rp
                   JOIN order_products p ON p.id=rp.product_id
                    WHERE rp.request_id=r.id AND (
                        EXISTS(SELECT 1 FROM items i WHERE i.order_product_id=p.id AND i.stock_material=1
                               AND NOT EXISTS(SELECT 1 FROM product_stop_material_settlements ms
                                               WHERE ms.product_id=p.id AND ms.part_no=i.PartNo))
                        OR NOT EXISTS(SELECT 1 FROM product_stop_financial_settlements fs WHERE fs.product_id=p.id)
                        OR EXISTS(SELECT 1 FROM product_stop_financial_settlements fs
                                   WHERE fs.product_id=p.id AND NOT (
                                       fs.decision IN ('KEEP_ADVANCE','KEEP_PAYMENT','NO_PAYMENT')
                                       OR (fs.decision='REFUND' AND (fs.requires_prro=0 OR fs.prro_status='FISCALIZED'))
                                   ))
                    )
               )
            """,id);
    }
    private void audit(long id,long pid,String action,String note,Authentication auth) {
        db.update("UPDATE order_products SET production_revision=production_revision+1 WHERE id=?",pid);
        db.update("UPDATE orders SET calculation_revision=calculation_revision+1 WHERE OrderNo=?",id);
        var p=view(id,auth).products().stream().filter(v->v.id()==pid).findFirst().orElseThrow();
        var snapshot=new Confirmation(1,pid,p.revision(),p.widthMm(),p.heightMm(),p.configuration(),p.lines(),p.total(),auth.getName());
        db.update("INSERT INTO product_production_events(order_product_id,revision,action,actor,note,snapshot) VALUES(?,?,?,?,?,?)",
            pid,p.revision(),action,auth.getName(),note,encode(snapshot));
    }
    private JsonNode decode(String value) { try { return value==null?null:json.readTree(value); } catch(Exception e) { throw new IllegalStateException("Saved workshop JSON",e); } }
    private String encode(Object value) { try { return json.writeValueAsString(value); } catch(Exception e) { throw new IllegalStateException("Workshop JSON",e); } }
    private static PreviewException conflict(String text) { return new PreviewException(HttpStatus.CONFLICT,"WORKSHOP_CONFLICT",text); }
}
