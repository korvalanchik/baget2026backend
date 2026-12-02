ALTER TABLE product_stop_financial_settlements
    ADD COLUMN refund_cash_account_id BIGINT NULL AFTER cash_account_id,
    ADD CONSTRAINT fk_stop_financial_refund_cash_account
        FOREIGN KEY (refund_cash_account_id) REFERENCES cash_accounts(id);
