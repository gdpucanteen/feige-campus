-- V96: 担保型支付单"同一业务对象只允许一张 live 单"的存储层唯一（BUG-01 修复）
--
-- 背景：PaymentApplicationService.createPaymentInTx 的 findLiveByBiz → insert 是
-- check-then-act：同一 bizId 的两路并发（不同幂等键）都可能在对方 insert 前查到空列表，
-- 各自通过受理闸后双双落单，两笔都能被渠道收款；第二笔会进担保户但无业务订单承接
-- （审计 BUG-01，audit-evidence/20261022-bug-hunt/backend.md）。
--
-- 语义：生成列只在"担保业务 + live 状态"下取 {tenant_id}:{biz_type}:{HEX(biz_id)}，
-- 终态（CLOSED/FAILED/REFUNDED_*）为 NULL；MySQL 唯一索引不约束 NULL，因此：
--   * SECONDHAND / ERRAND 的同一业务对象在 CREATED/AUTHORIZED/PAID 期间只允许一张单；
--   * 业务单终态后可重新发起支付（NULL 不占索引）；
--   * 钱包充值（biz_type/biz_id 为 NULL）完全不受约束，多笔并存语义保持。
-- 并发输家由仓储 insert 的 1062 翻译为 PAYMENT_STATE_TRANSITION_DENIED(409)，
-- 命令层同时 abandon 幂等键（见 PaymentApplicationService.createPaymentInTx）。
--
-- 纯 ALTER：无新表、无新 *_ciphertext 列，schema_catalog 不需要新登记（V21 口径）。
ALTER TABLE payment_order
    ADD COLUMN live_escrow_biz_key VARCHAR(96)
        GENERATED ALWAYS AS (
            CASE
                WHEN state IN ('CREATED', 'AUTHORIZED', 'PAID')
                     AND biz_type IN ('SECONDHAND', 'ERRAND')
                     AND biz_id IS NOT NULL
                THEN CONCAT(tenant_id, ':', biz_type, ':', HEX(biz_id))
            END
        ) STORED;

CREATE UNIQUE INDEX uk_payment_escrow_live ON payment_order (live_escrow_biz_key);
