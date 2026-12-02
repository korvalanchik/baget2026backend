ALTER TABLE order_products
    ADD COLUMN production_started_at TIMESTAMP(6) NULL AFTER accepted_at;

-- Preserve the production-start fact for products that entered active work before this marker existed.
UPDATE order_products p
JOIN (
    SELECT order_product_id, MIN(created_at) AS started_at
      FROM product_production_events
     WHERE action IN ('STATE_IN_PROGRESS','COMPLETE')
     GROUP BY order_product_id
) e ON e.order_product_id=p.id
   SET p.production_started_at=e.started_at
 WHERE p.production_started_at IS NULL;
