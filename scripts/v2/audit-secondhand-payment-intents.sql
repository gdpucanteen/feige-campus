-- Feige Campus V2 secondhand payment intent amount audit (read only).
-- Run on a migrated MySQL 8.4 snapshot; Finance must reconcile each returned row
-- with provider statements before changing financial facts. Closed/failed
-- attempts are excluded because they cannot still collect funds.
SELECT p.tenant_id,
       p.id AS payment_id,
       p.state AS payment_state,
       p.channel,
       p.merchant_id,
       p.business_type,
       p.business_id,
       p.biz_type,
       p.biz_id,
       o.id AS order_id,
       o.order_no,
       o.order_state,
       o.payment_state AS order_payment_state,
       p.amount_minor AS payment_amount_minor,
       p.currency AS payment_currency,
       o.amount_minor AS order_amount_minor,
       o.currency AS order_currency,
       f.buyer_total_minor AS fee_buyer_total_minor,
       f.currency AS fee_currency,
       ABS(CAST(p.amount_minor AS DECIMAL(30, 0)) - o.amount_minor) AS charge_difference_minor,
       ABS(CAST(p.amount_minor AS DECIMAL(30, 0)) - f.buyer_total_minor) AS fee_difference_minor,
       (p.biz_type IS NOT NULL AND p.business_type IS NOT NULL
            AND p.biz_type <> p.business_type) AS business_type_conflict
  FROM payment_order p
  LEFT JOIN secondhand_order o
    ON o.tenant_id = p.tenant_id
   AND o.id = CASE
       WHEN p.biz_type = 'SECONDHAND' THEN COALESCE(p.biz_id, p.business_id)
       WHEN p.business_type = 'SECONDHAND' THEN p.business_id
       ELSE NULL
   END
  LEFT JOIN secondhand_fee_snapshot f
    ON f.tenant_id = p.tenant_id AND f.order_id = o.id
 WHERE (p.biz_type = 'SECONDHAND' OR p.business_type = 'SECONDHAND')
   AND p.state IN ('CREATED', 'AUTHORIZED', 'PAID', 'REFUNDED_PARTIAL', 'REFUNDED_FULL')
   AND (o.id IS NULL OR f.order_id IS NULL
        OR p.amount_minor <> o.amount_minor OR p.currency <> o.currency
        OR p.amount_minor <> f.buyer_total_minor OR p.currency <> f.currency
        OR (p.biz_type IS NOT NULL AND p.business_type IS NOT NULL
            AND p.biz_type <> p.business_type))
 ORDER BY p.tenant_id, p.state, p.id;
