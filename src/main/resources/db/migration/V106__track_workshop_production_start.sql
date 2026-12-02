ALTER TABLE order_products
    ADD COLUMN production_started_at TIMESTAMP(6) NULL AFTER accepted_at;

-- Preserve the production-start fact for products that entered active work before this marker existed.
-- V55 migrated legacy orders directly into IN_PROGRESS/COMPLETED without production event rows.
UPDATE order_products p
LEFT JOIN (
    SELECT order_product_id, MIN(created_at) AS started_at
      FROM product_production_events
     WHERE action IN ('STATE_IN_PROGRESS','COMPLETE')
     GROUP BY order_product_id
) e ON e.order_product_id=p.id
   SET p.production_started_at=COALESCE(e.started_at,p.accepted_at,p.completed_at,CURRENT_TIMESTAMP(6))
 WHERE p.production_started_at IS NULL
   AND (e.order_product_id IS NOT NULL OR p.production_state IN ('IN_PROGRESS','PAUSED','COMPLETED'));
