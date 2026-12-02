CREATE TABLE workshop_stop_requests (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_no BIGINT NOT NULL,
    initiator VARCHAR(20) NOT NULL,
    reason_type VARCHAR(30) NOT NULL,
    reason_code VARCHAR(60) NOT NULL DEFAULT '',
    note VARCHAR(2000) NOT NULL DEFAULT '',
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING_SETTLEMENT',
    actor VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    completed_at TIMESTAMP(6) NULL,
    KEY ix_workshop_stop_request_order(order_no, created_at),
    KEY ix_workshop_stop_request_status(status, created_at),
    CONSTRAINT fk_workshop_stop_request_order FOREIGN KEY(order_no) REFERENCES orders(OrderNo),
    CONSTRAINT chk_workshop_stop_request_initiator CHECK (initiator IN ('MANAGER','WORKSHOP')),
    CONSTRAINT chk_workshop_stop_request_reason CHECK (reason_type IN ('CLIENT_REFUSAL','WORKSHOP_UNABLE')),
    CONSTRAINT chk_workshop_stop_request_status CHECK (status IN ('PENDING_SETTLEMENT','COMPLETED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE workshop_stop_request_products (
    request_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    PRIMARY KEY(request_id, product_id),
    KEY ix_workshop_stop_request_product(product_id),
    CONSTRAINT fk_workshop_stop_request_product_request FOREIGN KEY(request_id) REFERENCES workshop_stop_requests(id),
    CONSTRAINT fk_workshop_stop_request_product_product FOREIGN KEY(product_id) REFERENCES order_products(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
