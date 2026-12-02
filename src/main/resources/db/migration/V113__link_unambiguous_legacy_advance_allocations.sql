-- Historical advance allocations are safe to attach automatically only when the customer has exactly one advance source.
-- Ambiguous customers remain unlinked and are surfaced for manual accounting reconciliation.
UPDATE customer_transactions allocation
JOIN (
    SELECT customer_id, MIN(id) AS source_transaction_id
      FROM customer_transactions
     WHERE type='ADVANCE' AND amount>0
     GROUP BY customer_id
    HAVING COUNT(*)=1
) source ON source.customer_id=allocation.customer_id
   SET allocation.parent_transaction_id=source.source_transaction_id
 WHERE allocation.type='ADVANCE_ALLOCATION'
   AND allocation.active=1
   AND allocation.parent_transaction_id IS NULL;
