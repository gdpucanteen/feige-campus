-- Feige Campus V2 secondhand payment amount audit (read only).
-- Run against a migrated MySQL 8.4 snapshot before release. Review paid rows with Finance;
-- never infer a replacement amount or update financial facts from this query.
SELECT o.tenant_id,
       o.order_state,
       o.payment_state,
       COUNT(*) AS affected_orders,
       SUM(f.order_id IS NULL) AS missing_fee_snapshots,
       SUM(f.order_id IS NOT NULL
           AND (o.amount_minor <> f.buyer_total_minor OR o.currency <> f.currency)) AS mismatched_fee_snapshots,
       SUM(CASE WHEN f.order_id IS NOT NULL
                THEN ABS(CAST(o.amount_minor AS DECIMAL(30, 0)) - f.buyer_total_minor)
                ELSE 0 END) AS gross_amount_difference_minor
  FROM secondhand_order o
  LEFT JOIN secondhand_fee_snapshot f
    ON f.tenant_id = o.tenant_id AND f.order_id = o.id
 WHERE (o.amount_minor > 0 OR f.buyer_total_minor > 0)
   AND (f.order_id IS NULL
        OR o.amount_minor <> f.buyer_total_minor
        OR o.currency <> f.currency)
 GROUP BY o.tenant_id, o.order_state, o.payment_state
 ORDER BY o.tenant_id, o.order_state, o.payment_state;
