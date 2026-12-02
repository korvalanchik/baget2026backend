CREATE TABLE product_stop_material_settlements (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    product_id BIGINT NOT NULL,
    part_no BIGINT NOT NULL,
    taken DECIMAL(24,6) NOT NULL,
    used DECIMAL(24,6) NOT NULL,
    returned DECIMAL(24,6) NOT NULL,
    scrapped DECIMAL(24,6) NOT NULL,
    note VARCHAR(1000) NOT NULL DEFAULT '',
    actor VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uq_product_stop_material_part(product_id,part_no),
    CONSTRAINT fk_stop_material_product FOREIGN KEY(product_id) REFERENCES order_products(id),
    CONSTRAINT fk_stop_material_part FOREIGN KEY(part_no) REFERENCES parts(PartNo),
    CONSTRAINT chk_stop_material_nonnegative CHECK (
        taken >= 0 AND used >= 0 AND returned >= 0 AND scrapped >= 0
    ),
    CONSTRAINT chk_stop_material_reconciled CHECK (taken = used + returned + scrapped)
);
