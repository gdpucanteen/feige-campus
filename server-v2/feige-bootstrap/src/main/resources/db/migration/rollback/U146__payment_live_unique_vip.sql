-- Rollback V146：恢复 V96 的生成列定义（仅 SECONDHAND/ERRAND 受 live 唯一约束）。
DROP INDEX uk_payment_escrow_live ON payment_order;

ALTER TABLE payment_order
    MODIFY COLUMN live_escrow_biz_key VARCHAR(96)
        GENERATED ALWAYS AS (
            CASE
                WHEN state IN ('CREATED', 'AUTHORIZED', 'PAID')
                     AND biz_type IN ('SECONDHAND', 'ERRAND')
                     AND biz_id IS NOT NULL
                THEN CONCAT(tenant_id, ':', biz_type, ':', HEX(biz_id))
            END
        ) STORED;

CREATE UNIQUE INDEX uk_payment_escrow_live ON payment_order (live_escrow_biz_key);
