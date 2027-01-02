package com.example.baget.commercial;

import com.example.baget.calculation.preview.PreviewException;
import com.example.baget.users.User;
import com.example.baget.users.UsersRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import static com.example.baget.commercial.ProductTermsApproval.*;

@Service
@Transactional
public class ProductTermsApprovalService {
    private final JdbcTemplate db;
    private final UsersRepository users;
    private final ObjectMapper json;

    public ProductTermsApprovalService(JdbcTemplate db, UsersRepository users, ObjectMapper json) {
        this.db = db;
        this.users = users;
        this.json = json;
    }

    public record ProposalRequest(
            @DecimalMin("0.00") @Digits(integer = 22, fraction = 2) BigDecimal proposedPrice,
            LocalDate proposedDueDate,
            @Size(max = 2000) String note) {}
    public record DecisionRequest(
            @jakarta.validation.constraints.Positive long expectedRevision,
            @NotNull Decision decision,
            @Size(max = 2000) String note) {}

    private User user(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) throw denied();
        User actor = users.findByUsername(auth.getName()).orElseThrow(ProductTermsApprovalService::denied);
        if (!hasRole(actor, "ROLE_ADMIN", "ROLE_COUNTER", "ROLE_LEVEL2", "ROLE_MANAGER",
                "ROLE_SELLER", "ROLE_FOREMAN", "ROLE_ACCOUNTANT", "ROLE_BOOKKEEPER")) throw denied();
        return actor;
    }

    private boolean hasRole(User actor, String... roles) {
        Set<String> allowed = Set.of(roles);
        return actor.getRoles().stream().anyMatch(role -> allowed.contains(role.getName()));
    }

    private Map<String, Object> lockProduct(long productId, Authentication auth) {
        User actor = user(auth);
        List<Map<String, Object>> orderRows = db.queryForList(
                "SELECT order_no AS orderNo FROM order_products WHERE id=?", productId);
        if (orderRows.size() != 1) throw conflict("Виріб не знайдено");
        long orderNo = ((Number) orderRows.get(0).get("orderNo")).longValue();

        // Every terms mutation and the legacy commercial decision lock the order first.
        db.queryForObject("SELECT OrderNo FROM orders WHERE OrderNo=? FOR UPDATE", Long.class, orderNo);
        List<Map<String, Object>> products = db.queryForList("""
                SELECT p.id AS productId, p.order_no AS orderNo, p.due_date AS dueDate,
                       p.active, p.production_confirmed, o.BranchNo AS branchNo, o.StatusOrder AS orderStatus
                  FROM order_products p JOIN orders o ON o.OrderNo=p.order_no
                 WHERE p.id=?
                """, productId);
        if (products.size() != 1) throw conflict("Виріб не знайдено");
        Map<String, Object> product = products.get(0);
        long branchNo = ((Number) product.get("branchNo")).longValue();
        if (!hasRole(actor, "ROLE_ADMIN") && actor.getAllowedBranches().stream()
                .noneMatch(branch -> branch.getBranchNo() == branchNo)) throw denied();
        if (number(product.get("active")) == 0 || number(product.get("production_confirmed")) != 0
                || Set.of(5, 10).contains(((Number) product.get("orderStatus")).intValue())) {
            throw conflict("Для завершеного або скасованого виробу змінювати умови не можна");
        }
        return product;
    }

    /** Reconciles the active terms proposal with every newly persisted measurement. */
    public void measuredPrice(long productId, BigDecimal baseline, BigDecimal current,
                              boolean priceNeedsApproval, String actor, String note) {
        List<Map<String, Object>> rows = db.queryForList("""
                SELECT * FROM product_terms_approval
                 WHERE product_id=? AND status IN ('WAITING','RETURNED_FOR_CLARIFICATION') FOR UPDATE
                """, productId);
        Map<String, Object> active = rows.isEmpty() ? null : rows.get(0);
        if (!priceNeedsApproval) {
            if (active == null || active.get("proposed_price") == null) return;
            long id = ((Number) active.get("id")).longValue();
            long revision = ((Number) active.get("revision")).longValue() + 1;
            LocalDate originalDate = date(active.get("original_due_date"));
            LocalDate proposedDate = date(active.get("proposed_due_date"));
            String message = note == null ? "" : note.trim();
            if (originalDate != null && proposedDate != null) {
                db.update("""
                        UPDATE product_terms_approval
                           SET proposal_type='DEADLINE',original_price=NULL,proposed_price=NULL,
                               status='WAITING',revision=?,note=?,decided_by=NULL,decided_at=NULL
                         WHERE id=?
                        """, revision, message, id);
                event(id, revision, "PRICE_AUTO_RESOLVED_DEADLINE_RETAINED", actor, message,
                        snapshot(productId, ProposalType.DEADLINE, null, null,
                                originalDate, proposedDate, "WAITING", revision));
            } else {
                db.update("""
                        UPDATE product_terms_approval
                           SET status='AUTO_RESOLVED',revision=?,note=?,decided_by=?,decided_at=CURRENT_TIMESTAMP(6)
                         WHERE id=?
                        """, revision, message, actor, id);
                event(id, revision, "PRICE_AUTO_RESOLVED", actor, message,
                        snapshot(productId, ProposalType.valueOf(String.valueOf(active.get("proposal_type"))),
                                (BigDecimal) active.get("original_price"), (BigDecimal) active.get("proposed_price"),
                                originalDate, proposedDate, "AUTO_RESOLVED", revision));
            }
            return;
        }
        BigDecimal originalPrice = active != null && active.get("original_price") != null
                ? (BigDecimal) active.get("original_price") : baseline;
        LocalDate originalDate = active == null ? null : date(active.get("original_due_date"));
        LocalDate proposedDate = active == null ? null : date(active.get("proposed_due_date"));
        ProposalType type = originalDate == null ? ProposalType.PRICE : ProposalType.PRICE_AND_DEADLINE;
        long id;
        long revision;
        String message = note == null ? "" : note.trim();
        if (active == null) {
            db.update("""
                    INSERT INTO product_terms_approval
                      (product_id,proposal_type,original_price,proposed_price,status,revision,note,created_by)
                    VALUES (?,?,?,?,'WAITING',1,?,?)
                    """, productId, type.name(), originalPrice, current, message, actor);
            id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            revision = 1;
        } else {
            id = ((Number) active.get("id")).longValue();
            revision = ((Number) active.get("revision")).longValue() + 1;
            db.update("""
                    UPDATE product_terms_approval
                       SET proposal_type=?,original_price=?,proposed_price=?,original_due_date=?,proposed_due_date=?,status='WAITING',
                           revision=?,note=?,decided_by=NULL,decided_at=NULL
                     WHERE id=?
                    """, type.name(), originalPrice, current, originalDate, proposedDate, revision, message, id);
        }
        Map<String, Object> snap = snapshot(productId, type, originalPrice, current, originalDate, proposedDate, "WAITING", revision);
        event(id, revision, "MEASURED_PRICE_PROPOSED", actor, message, snap);
    }

    public Object propose(long productId, ProposalRequest request, Authentication auth) {
        if (request == null || (request.proposedPrice() == null && request.proposedDueDate() == null))
            throw conflict("Вкажіть нову ціну, нову дату або обидві умови");
        if (!hasRole(user(auth), "ROLE_ADMIN", "ROLE_MANAGER", "ROLE_SELLER", "ROLE_LEVEL2", "ROLE_COUNTER", "ROLE_FOREMAN"))
            throw denied();
        Map<String, Object> product = lockProduct(productId, auth);
        List<Map<String, Object>> latestRows = db.queryForList(
                "SELECT status FROM product_terms_approval WHERE product_id=? ORDER BY id DESC LIMIT 1", productId);
        if (!latestRows.isEmpty() && "CLIENT_DECLINED".equals(latestRows.get(0).get("status")))
            throw conflict("Клієнт остаточно відмовився від виробу. Спочатку завершіть його зупинку та врегулювання");
        if (request.proposedPrice() != null && request.proposedPrice().signum() < 0)
            throw conflict("Ціна не може бути від’ємною");

        List<Map<String, Object>> activeRows = db.queryForList("""
                SELECT * FROM product_terms_approval
                 WHERE product_id=? AND status IN ('WAITING','RETURNED_FOR_CLARIFICATION') FOR UPDATE
                """, productId);
        Map<String, Object> active = activeRows.isEmpty() ? null : activeRows.get(0);
        BigDecimal originalPrice = active == null ? null : (BigDecimal) active.get("original_price");
        BigDecimal proposedPrice = active == null ? null : (BigDecimal) active.get("proposed_price");
        LocalDate originalDate = active == null ? null : date(active.get("original_due_date"));
        LocalDate proposedDate = active == null ? null : date(active.get("proposed_due_date"));

        if (request.proposedPrice() != null) {
            List<Map<String, Object>> prices = db.queryForList(
                    "SELECT baseline_retail,current_retail,state FROM product_price_approval WHERE product_id=? FOR UPDATE", productId);
            if (prices.isEmpty() || prices.get(0).get("current_retail") == null)
                throw conflict("Для виробу ще немає актуального розрахунку ціни");
            if (originalPrice == null) originalPrice = (BigDecimal) prices.get(0).get("baseline_retail");
            if (!Set.of("WAITING", "REJECTED").contains(prices.get(0).get("state")))
                throw conflict("Для цієї зміни ціни не потрібне окреме погодження або розрахунок ще не заблокований");
            BigDecimal calculatedPrice = (BigDecimal) prices.get(0).get("current_retail");
            proposedPrice = request.proposedPrice();
            if (proposedPrice.compareTo(calculatedPrice) != 0)
                throw conflict("Запропонована ціна має відповідати останньому розрахунку виробу");
            if (proposedPrice.compareTo(originalPrice) == 0)
                throw conflict("Нова ціна не відрізняється від початкової");
        }
        if (request.proposedDueDate() != null) {
            if (originalDate == null) originalDate = date(product.get("dueDate"));
            if (originalDate == null) throw conflict("У виробу не задано початкову дату виготовлення");
            proposedDate = request.proposedDueDate();
            if (proposedDate.equals(originalDate)) throw conflict("Нова дата не відрізняється від початкової");
        }

        ProposalType type = originalPrice != null
                ? (originalDate != null ? ProposalType.PRICE_AND_DEADLINE : ProposalType.PRICE)
                : ProposalType.DEADLINE;
        long id;
        long revision;
        String note = request.note() == null ? "" : request.note().trim();
        if (active == null) {
            db.update("""
                    INSERT INTO product_terms_approval
                      (product_id,proposal_type,original_price,proposed_price,original_due_date,proposed_due_date,
                       status,revision,note,created_by)
                    VALUES (?,?,?,?,?,?,'WAITING',1,?,?)
                    """, productId, type.name(), originalPrice, proposedPrice, originalDate, proposedDate, note, auth.getName());
            id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            revision = 1;
        } else {
            id = ((Number) active.get("id")).longValue();
            revision = ((Number) active.get("revision")).longValue() + 1;
            db.update("""
                    UPDATE product_terms_approval
                       SET proposal_type=?,original_price=?,proposed_price=?,original_due_date=?,proposed_due_date=?,
                           status='WAITING',revision=?,note=?,decided_by=NULL,decided_at=NULL
                     WHERE id=?
                    """, type.name(), originalPrice, proposedPrice, originalDate, proposedDate, revision, note, id);
        }
        event(id, revision, "PROPOSED", auth.getName(), note,
                snapshot(productId, type, originalPrice, proposedPrice, originalDate, proposedDate, "WAITING", revision));
        db.update("UPDATE orders SET calculation_revision=calculation_revision+1 WHERE OrderNo=?",
                ((Number) product.get("orderNo")).longValue());
        return read(productId, auth);
    }

    public Object decide(long productId, DecisionRequest request, Authentication auth) {
        if (request == null || request.expectedRevision() <= 0 || request.decision() == null)
            throw conflict("Некоректне рішення або revision");
        if (!hasRole(user(auth), "ROLE_ADMIN", "ROLE_MANAGER", "ROLE_SELLER", "ROLE_LEVEL2", "ROLE_COUNTER"))
            throw denied();
        Map<String, Object> product = lockProduct(productId, auth);
        List<Map<String, Object>> rows = db.queryForList("""
                SELECT * FROM product_terms_approval
                 WHERE product_id=? AND status IN ('WAITING','RETURNED_FOR_CLARIFICATION') FOR UPDATE
                """, productId);
        if (rows.size() != 1) throw conflict("Немає активної пропозиції умов");
        Map<String, Object> row = rows.get(0);
        long revision = ((Number) row.get("revision")).longValue();
        if (revision != request.expectedRevision()) throw conflict("Пропозицію вже змінено. Оновіть картку");

        String status = switch (request.decision()) {
            case APPROVE -> "APPROVED";
            case RETURN_FOR_CLARIFICATION -> "RETURNED_FOR_CLARIFICATION";
            case CLIENT_DECLINED -> "CLIENT_DECLINED";
        };
        if (request.decision() == Decision.APPROVE) {
            LocalDate originalDate = date(row.get("original_due_date"));
            LocalDate proposedDate = date(row.get("proposed_due_date"));
            if (proposedDate != null) {
                int changed = db.update("""
                        UPDATE order_products SET due_date=?
                         WHERE id=? AND (due_date=? OR (due_date IS NULL AND ? IS NULL))
                        """, proposedDate, productId, originalDate, originalDate);
                if (changed != 1) throw conflict("Дата виробу змінилася після створення пропозиції. Потрібне повторне узгодження");
            }
            if (row.get("proposed_price") != null) {
                int changed = db.update("""
                        UPDATE product_price_approval SET state='APPROVED',revision=revision+1
                         WHERE product_id=? AND current_retail=? AND state IN ('WAITING','REJECTED')
                        """, productId, row.get("proposed_price"));
                if (changed != 1) throw conflict("Розрахунок ціни змінився. Потрібно повторно погодити ціну");
            }
        } else if (row.get("proposed_price") != null) {
            db.update("""
                    UPDATE product_price_approval SET state='REJECTED',revision=revision+1
                     WHERE product_id=? AND state IN ('WAITING','REJECTED')
                    """, productId);
        }

        long nextRevision = revision + 1;
        String note = request.note() == null ? "" : request.note().trim();
        db.update("""
                UPDATE product_terms_approval
                   SET status=?,revision=?,note=?,decided_by=?,decided_at=CURRENT_TIMESTAMP(6)
                 WHERE id=?
                """, status, nextRevision, note, auth.getName(), row.get("id"));
        event(((Number) row.get("id")).longValue(), nextRevision, request.decision().name(), auth.getName(), note,
                snapshot(productId, ProposalType.valueOf(String.valueOf(row.get("proposal_type"))),
                        (BigDecimal) row.get("original_price"), (BigDecimal) row.get("proposed_price"),
                        date(row.get("original_due_date")), date(row.get("proposed_due_date")), status, nextRevision));
        db.update("UPDATE orders SET calculation_revision=calculation_revision+1 WHERE OrderNo=?",
                ((Number) product.get("orderNo")).longValue());
        return read(productId, auth);
    }

    public Object read(long productId, Authentication auth) {
        authorizeProductRead(productId, auth);
        List<Map<String, Object>> proposals = db.queryForList(
                "SELECT * FROM product_terms_approval WHERE product_id=? ORDER BY id DESC", productId);
        List<Map<String, Object>> events = db.queryForList("""
                SELECT e.revision,e.action,e.actor,e.note,e.snapshot,e.created_at AS createdAt
                  FROM product_terms_approval_events e JOIN product_terms_approval a ON a.id=e.approval_id
                 WHERE a.product_id=? ORDER BY e.id DESC LIMIT 100
                """, productId);
        return Map.of("productId", productId, "proposals", proposals, "events", events);
    }

    private void authorizeProductRead(long productId, Authentication auth) {
        User actor = user(auth);
        List<Map<String, Object>> rows = db.queryForList("""
                SELECT o.BranchNo AS branchNo
                  FROM order_products p JOIN orders o ON o.OrderNo=p.order_no
                 WHERE p.id=?
                """, productId);
        if (rows.size() != 1) throw conflict("Виріб не знайдено");
        long branchNo = ((Number) rows.get(0).get("branchNo")).longValue();
        if (!hasRole(actor, "ROLE_ADMIN") && actor.getAllowedBranches().stream()
                .noneMatch(branch -> branch.getBranchNo() == branchNo)) throw denied();
    }

    public Object pending(Authentication auth) {
        User actor = user(auth);
        return db.queryForList("""
                SELECT a.id,a.product_id AS productId,p.order_no AS orderNo,p.client_product_id AS productName,
                       o.BranchNo AS branchNo,b.BranchName AS branchName,c.Company AS customerName,
                       a.proposal_type AS proposalType,a.original_price AS originalPrice,a.proposed_price AS proposedPrice,
                       a.original_due_date AS originalDueDate,a.proposed_due_date AS proposedDueDate,
                       a.status,a.revision,a.note,a.created_at AS createdAt
                  FROM product_terms_approval a JOIN order_products p ON p.id=a.product_id
                  JOIN orders o ON o.OrderNo=p.order_no JOIN branches b ON b.BranchNo=o.BranchNo
                  JOIN customer c ON c.CustNo=o.CustNo
                 WHERE a.status IN ('WAITING','RETURNED_FOR_CLARIFICATION') AND p.active=1
                 ORDER BY a.created_at,a.id
                """).stream().filter(row -> hasRole(actor, "ROLE_ADMIN") || actor.getAllowedBranches().stream()
                .anyMatch(branch -> branch.getBranchNo() == ((Number) row.get("branchNo")).longValue())).toList();
    }

    private void event(long id, long revision, String action, String actor, String note, Object snapshot) {
        try {
            db.update("""
                    INSERT INTO product_terms_approval_events(approval_id,revision,action,actor,note,snapshot)
                    VALUES(?,?,?,?,?,?)
                    """, id, revision, action, actor, note, json.writeValueAsString(snapshot));
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot serialize product terms approval event", exception);
        }
    }

    private Map<String, Object> snapshot(long productId, ProposalType type, BigDecimal originalPrice,
            BigDecimal proposedPrice, LocalDate originalDate, LocalDate proposedDate, String status, long revision) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("productId", productId); result.put("type", type); result.put("originalPrice", originalPrice);
        result.put("proposedPrice", proposedPrice); result.put("originalDueDate", originalDate);
        result.put("proposedDueDate", proposedDate); result.put("status", status); result.put("revision", revision);
        return result;
    }

    private LocalDate date(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate localDate) return localDate;
        if (value instanceof java.sql.Date sqlDate) return sqlDate.toLocalDate();
        return LocalDate.parse(value.toString());
    }

    private int number(Object value) {
        if (value == null) return 0;
        return value instanceof Boolean bool ? (bool ? 1 : 0) : ((Number) value).intValue();
    }

    private static PreviewException denied() {
        return new PreviewException(HttpStatus.FORBIDDEN, "COMMERCIAL_ACCESS", "Немає доступу до цієї дії або філії");
    }

    private static PreviewException conflict(String message) {
        return new PreviewException(HttpStatus.CONFLICT, "PRODUCT_TERMS_APPROVAL", message);
    }
}
