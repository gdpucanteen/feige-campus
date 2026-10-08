-- U37__errand_v4_fulfillment.sql (rollback of V37)
-- 前置条件（执行本回滚前必须完成，违者等同数据事故）：
--   1. 已对 errand 相关 6 张新表与 errand_order 完成全量备份/导出（mysqldump 或受控导出脚本），
--      回滚会丢弃 V37 之后产生的争议、证据、定位、收货码、手机号窗口与完成事实明细。
--   2. 已停止跑腿写入流量（停写闸门），回滚期间无新订单进入 V4 状态。
-- 不可逆点（在发布清单中已声明）：
--   - 完成方式拆分（COMPLETED_* → COMPLETED）有损：MANUAL/ADMIN/AUTO 的区分在旧词表里不存在，
--     完成事实明细表被整表丢弃；回滚只恢复旧状态词表，不恢复拆分信息。
--   - V37 之后新产生的 errand_dispute/errand_evidence/errand_location_track 行被删除。
-- 顺序：先删事实表，再撤 errand_order 列，最后还原状态词表（列还原后长状态值放不进旧语义，
-- 但 order_state 是 VARCHAR(24)，'DELIVERED_AWAITING_CONFIRMATION' 29 字符 > 24 ——
-- 因此必须先收缩回旧值再撤列依赖；本回滚按此顺序执行）。

-- ---------------------------------------------------------------- 1. 事实表
DROP TABLE IF EXISTS `errand_phone_window`;
DROP TABLE IF EXISTS `errand_dispute`;
DROP TABLE IF EXISTS `errand_location_track`;
DROP TABLE IF EXISTS `errand_receipt_code`;
DROP TABLE IF EXISTS `errand_evidence`;
DROP TABLE IF EXISTS `errand_completion_fact`;

-- ---------------------------------------------------------------- 2. 状态词表还原（先于撤列）
UPDATE errand_order SET order_state = 'DELIVERED' WHERE order_state = 'DELIVERED_AWAITING_CONFIRMATION';
UPDATE errand_order SET order_state = 'CREATED' WHERE order_state = 'UNPAID';
UPDATE errand_order SET order_state = 'COMPLETED' WHERE order_state IN ('COMPLETED_MANUAL', 'COMPLETED_AUTO', 'COMPLETED_ADMIN');
-- 折叠的 EXPIRED 还原：close_kind 记录了原值；USER_CANCEL 保持 CANCELLED
UPDATE errand_order SET order_state = 'EXPIRED'
WHERE order_state = 'CANCELLED' AND close_kind IN ('EXPIRED_NO_PAYMENT', 'EXPIRED_NO_RIDER', 'RIDER_DEFAULT');
-- 状态值已收缩，恢复 V1 的列宽
ALTER TABLE errand_order
    MODIFY COLUMN order_state VARCHAR(24) NOT NULL COMMENT 'CREATED/PAID/ACCEPTED/PICKED_UP/DELIVERED/COMPLETED/CANCELLED/EXPIRED';

-- ---------------------------------------------------------------- 3. 目录登记撤销
DELETE FROM schema_catalog WHERE created_by_migration = 'V37__errand_v4_fulfillment.sql';

-- ---------------------------------------------------------------- 4. 撤销 errand_order V4 列与索引
ALTER TABLE errand_order
    DROP KEY idx_errand_auto_complete,
    DROP KEY idx_errand_block_reason,
    DROP KEY idx_errand_completion_method,
    DROP COLUMN phone_hidden_at,
    DROP COLUMN dispute_resolved_by,
    DROP COLUMN dispute_resolved_at,
    DROP COLUMN dispute_category,
    DROP COLUMN dispute_opened_by,
    DROP COLUMN dispute_opened_at,
    DROP COLUMN dispute_kind,
    DROP COLUMN dispute_status,
    DROP COLUMN completion_backfilled,
    DROP COLUMN completion_method,
    DROP COLUMN close_kind,
    DROP COLUMN risk_level,
    DROP COLUMN auto_completion_block_reason,
    DROP COLUMN auto_complete_deadline_at,
    DROP COLUMN risk_exempt,
    DROP COLUMN post_sale_window_days,
    DROP COLUMN evidence_retention_days,
    DROP COLUMN receipt_code_max_attempts,
    DROP COLUMN auto_complete_hours,
    DROP COLUMN phone_visible_minutes,
    DROP COLUMN delivery_evidence_max,
    DROP COLUMN delivery_evidence_min,
    DROP COLUMN delivery_evidence_req,
    DROP COLUMN pickup_evidence_max,
    DROP COLUMN pickup_evidence_min,
    DROP COLUMN pickup_evidence_req,
    DROP COLUMN policy_version;
