package com.example.baget.paspartu;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.baget.calculation.preview.PreviewException;

import java.util.List;

@Service
@Transactional(readOnly = true)
public class PaspartuArticleService {
    private static final java.util.Set<Long> PASPARTU_PARTS = java.util.Set.of(5160L, 28010L);
    private final JdbcTemplate db;

    public PaspartuArticleService(JdbcTemplate db) {
        this.db = db;
    }

    public record Article(long id, long partNo, String articleCode, String name, boolean active, int sortOrder) {}
    public record Request(Long partNo, String articleCode, String name, Boolean active, Integer sortOrder) {}

    public List<Article> active(Long partNo) {
        if (partNo == null || !PASPARTU_PARTS.contains(partNo)) {
            throw bad("Оберіть тип паспарту");
        }
        return db.query("""
            SELECT id, part_no, article_code, name, active, sort_order
              FROM paspartu_articles
             WHERE part_no=? AND active=1
             ORDER BY sort_order, article_code, id
            """, (rs, n) -> map(rs), partNo);
    }

    public List<Article> all() {
        return db.query("""
            SELECT id, part_no, article_code, name, active, sort_order
              FROM paspartu_articles
             ORDER BY part_no, sort_order, article_code, id
            """, (rs, n) -> map(rs));
    }

    @Transactional
    public Article create(Request request) {
        validate(request);
        try {
            db.update("""
                INSERT INTO paspartu_articles(part_no, article_code, name, active, sort_order)
                VALUES(?,?,?,?,?)
                """, request.partNo(), request.articleCode().trim(), request.name().trim(),
                    request.active(), request.sortOrder());
        } catch (DuplicateKeyException ex) {
            throw bad("Такий артикул уже існує для цього типу паспарту");
        }
        return find(db.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
    }

    @Transactional
    public Article update(long id, Request request) {
        validate(request);
        if (db.update("""
            UPDATE paspartu_articles
               SET part_no=?, article_code=?, name=?, active=?, sort_order=?
             WHERE id=?
            """, request.partNo(), request.articleCode().trim(), request.name().trim(),
                request.active(), request.sortOrder(), id) == 0) {
            throw new PreviewException(HttpStatus.NOT_FOUND, "PASPARTU_ARTICLE_NOT_FOUND", "Артикул паспарту не знайдено");
        }
        return find(id);
    }

    private void validate(Request r) {
        if (r == null || r.partNo() == null || !PASPARTU_PARTS.contains(r.partNo())
                || r.articleCode() == null || r.articleCode().isBlank() || r.articleCode().length() > 64
                || r.name() == null || r.name().isBlank() || r.name().length() > 120
                || r.active() == null || r.sortOrder() == null) {
            throw bad("Перевірте тип паспарту, артикул, назву та порядок сортування");
        }
    }

    private Article find(long id) {
        return db.queryForObject("""
            SELECT id, part_no, article_code, name, active, sort_order
              FROM paspartu_articles WHERE id=?
            """, (rs, n) -> map(rs), id);
    }

    private Article map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Article(rs.getLong("id"), rs.getLong("part_no"), rs.getString("article_code"),
                rs.getString("name"), rs.getBoolean("active"), rs.getInt("sort_order"));
    }

    private static PreviewException bad(String message) {
        return new PreviewException(HttpStatus.BAD_REQUEST, "INVALID_PASPARTU_ARTICLE", message);
    }
}
