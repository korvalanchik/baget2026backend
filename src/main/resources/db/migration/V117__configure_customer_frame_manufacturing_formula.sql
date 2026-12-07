-- Switch the existing customer-supplied frame operation from a flat per-piece
-- price to a per-meter work rate calculated from frame perimeter and profile width.
UPDATE parts p
JOIN customer_material_work_operations o ON o.part_no = p.PartNo
SET p.unit_type = 'METER',
    p.calculation_method = 'CUSTOMER_FRAME_MANUFACTURE',
    p.calculation_params = JSON_OBJECT(),
    p.Version = COALESCE(p.Version, 0) + 1
WHERE o.operation_code = 'FRAME_MANUFACTURE'
  AND p.part_kind = 'WORK';
