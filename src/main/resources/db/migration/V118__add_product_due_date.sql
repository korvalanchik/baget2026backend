ALTER TABLE order_products
    ADD COLUMN due_date DATE NULL AFTER total;

-- Existing products inherit the order's original planned completion date.
UPDATE order_products p
JOIN orders o ON o.OrderNo = p.order_no
   SET p.due_date = o.ShipDate
 WHERE p.due_date IS NULL;
