CREATE TABLE product_terms_approval (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    product_id BIGINT NOT NULL,
    proposal_type VARCHAR(32) NOT NULL,
    original_price DECIMAL(24,2) NULL,
    proposed_price DECIMAL(24,2) NULL,
    original_due_date DATE NULL,
    proposed_due_date DATE NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'WAITING',
    revision BIGINT NOT NULL DEFAULT 1,
    note VARCHAR(2000) NOT NULL DEFAULT '',
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    decided_by VARCHAR(255) NULL,
    decided_at TIMESTAMP(6) NULL,
    active_product_id BIGINT GENERATED ALWAYS AS (
        CASE WHEN status IN ('WAITING', 'RETURNED_FOR_CLARIFICATION') THEN product_id ELSE NULL END
    ) STORED,
    CONSTRAINT fk_product_terms_approval_product
        FOREIGN KEY (product_id) REFERENCES order_products(id),
    CONSTRAINT uq_product_terms_active_product UNIQUE (active_product_id),
    CONSTRAINT chk_product_terms_proposal_type CHECK (
        (proposal_type = 'PRICE'
            AND original_price IS NOT NULL AND proposed_price IS NOT NULL
            AND original_due_date IS NULL AND proposed_due_date IS NULL)
        OR
        (proposal_type = 'DEADLINE'
            AND original_price IS NULL AND proposed_price IS NULL
            AND original_due_date IS NOT NULL AND proposed_due_date IS NOT NULL)
        OR
        (proposal_type = 'PRICE_AND_DEADLINE'
            AND original_price IS NOT NULL AND proposed_price IS NOT NULL
            AND original_due_date IS NOT NULL AND proposed_due_date IS NOT NULL)
    ),
    CONSTRAINT chk_product_terms_values CHECK (
        (original_price IS NULL OR original_price >= 0)
        AND (proposed_price IS NULL OR proposed_price >= 0)
        AND (original_price IS NULL OR proposed_price IS NULL OR original_price <> proposed_price)
        AND (original_due_date IS NULL OR proposed_due_date IS NULL OR original_due_date <> proposed_due_date)
    ),
    CONSTRAINT chk_product_terms_status CHECK (
        status IN ('WAITING', 'RETURNED_FOR_CLARIFICATION', 'APPROVED', 'CLIENT_DECLINED')
    ),
    INDEX ix_product_terms_status_created (status, created_at),
    INDEX ix_product_terms_product_created (product_id, created_at)
);

CREATE TABLE product_terms_approval_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    approval_id BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    action VARCHAR(32) NOT NULL,
    actor VARCHAR(255) NOT NULL,
    note VARCHAR(2000) NOT NULL DEFAULT '',
    snapshot JSON NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_product_terms_events_approval
        FOREIGN KEY (approval_id) REFERENCES product_terms_approval(id),
    CONSTRAINT uq_product_terms_event_revision UNIQUE (approval_id, revision),
    INDEX ix_product_terms_events_history (approval_id, id)
);
