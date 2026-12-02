ALTER TABLE product_stop_financial_settlements
    DROP CHECK chk_stop_financial_decision,
    DROP INDEX uq_product_stop_financial_product,
    MODIFY source_transaction_id BIGINT NULL,
    ADD COLUMN source_type VARCHAR(20) NOT NULL DEFAULT 'ADVANCE' AFTER source_transaction_id,
    ADD COLUMN invoice_id BIGINT NULL AFTER source_type,
    ADD CONSTRAINT fk_stop_financial_invoice FOREIGN KEY (invoice_id) REFERENCES invoices(id),
    ADD CONSTRAINT uq_stop_financial_product_source UNIQUE (product_id, source_transaction_id),
    ADD CONSTRAINT chk_stop_financial_decision CHECK (decision IN ('KEEP_ADVANCE','KEEP_PAYMENT','REFUND','NO_PAYMENT')),
    DROP CHECK chk_stop_financial_amount,
    ADD CONSTRAINT chk_stop_financial_amount CHECK ((decision='NO_PAYMENT' AND amount=0) OR (decision<>'NO_PAYMENT' AND amount>0));