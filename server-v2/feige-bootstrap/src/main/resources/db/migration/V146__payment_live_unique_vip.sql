-- V146（VIP 会员支付防重，审查 P1，2026-11-06）：uk_payment_escrow_live 的生成列
-- 扩进 VIP biz_type。此前只有 SECONDHAND/ERRAND 受"同一业务对象仅一张 live 支付单"约束，
-- 会员购买在 createPayment 成功与 attachPayment 之间崩溃时，重试可再建一张 VIP 支付单
-- （权益行 uk_entitlement_payment 要 attach 成功才有值），出现"已付款、权益已激活、
-- 第二笔付款悬空且无自动退款"的窗口。存储层唯一键兜住：同一 entitlementId 的 VIP 单
-- 在 live 期只允许一张，并发输家由仓储 1062 → PAYMENT_STATE_TRANSITION_DENIED(409)。
-- 语义与 V96 完全一致：终态 NULL 不占索引（权益过期后可重新购买），钱包充值不受约束。

DROP INDEX uk_payment_escrow_live ON payment_order;

ALTER TABLE payment_order
    MODIFY COLUMN live_escrow_biz_key VARCHAR(96)
        GENERATED ALWAYS AS (
            CASE
                WHEN state IN ('CREATED', 'AUTHORIZED', 'PAID')
                     AND biz_type IN ('SECONDHAND', 'ERRAND', 'VIP')
                     AND biz_id IS NOT NULL
                THEN CONCAT(tenant_id, ':', biz_type, ':', HEX(biz_id))
            END
        ) STORED;

CREATE UNIQUE INDEX uk_payment_escrow_live ON payment_order (live_escrow_biz_key);
