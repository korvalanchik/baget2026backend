ALTER TABLE product_terms_approval
    DROP CHECK chk_product_terms_status,
    ADD CONSTRAINT chk_product_terms_status CHECK (
        status IN ('WAITING', 'RETURNED_FOR_CLARIFICATION', 'APPROVED', 'CLIENT_DECLINED', 'AUTO_RESOLVED')
    );
