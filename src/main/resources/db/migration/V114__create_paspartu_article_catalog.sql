-- Passepartout article catalogue is descriptive only; stock and pricing remain on parts.
CREATE TABLE paspartu_articles (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    part_no BIGINT NOT NULL,
    article_code VARCHAR(64) NOT NULL,
    name VARCHAR(120) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE KEY uq_paspartu_article_code (part_no, article_code),
    KEY ix_paspartu_article_active_order (part_no, active, sort_order, id),
    CONSTRAINT fk_paspartu_article_part FOREIGN KEY (part_no) REFERENCES parts (PartNo)
);
