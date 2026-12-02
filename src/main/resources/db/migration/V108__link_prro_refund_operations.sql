CREATE TABLE prro_refund_operation_links (
    refund_transaction_id BIGINT NOT NULL PRIMARY KEY,
    operation_id BIGINT NOT NULL,
    original_operation_id BIGINT NOT NULL,
    original_fiscal_document_id VARCHAR(100) NOT NULL,
    branch_no BIGINT NOT NULL,
    cash_account_id BIGINT NOT NULL,
    created_by VARCHAR(150) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_prro_refund_operation UNIQUE (operation_id),
    CONSTRAINT fk_prro_refund_transaction FOREIGN KEY (refund_transaction_id) REFERENCES customer_transactions(id),
    CONSTRAINT fk_prro_refund_operation FOREIGN KEY (operation_id) REFERENCES prro_operations(id),
    CONSTRAINT fk_prro_refund_original_operation FOREIGN KEY (original_operation_id) REFERENCES prro_operations(id),
    CONSTRAINT fk_prro_refund_branch FOREIGN KEY (branch_no) REFERENCES branches(BranchNo),
    CONSTRAINT fk_prro_refund_cash_account FOREIGN KEY (cash_account_id) REFERENCES cash_accounts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
