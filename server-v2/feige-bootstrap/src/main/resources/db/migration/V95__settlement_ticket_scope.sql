-- =====================================================================================
-- V95 结算唯一键细化到"工单粒度"：支持同一订单的多张部分退款工单
--
-- 背景：V15 的 uk_settlement_unique_key (tenant_id, aggregate_id, kind) 把
-- "同一订单同一种结算只能成功一次"写进索引。对放款/充值/提现这是对的，但二手退款
-- 的幂等键本来就精确到工单（<orderId>:ESCROW_REFUND:<ticketId>）：第一张部分退款结算后，
-- 第二张工单会被这个索引判成 SETTLEMENT_ALREADY_DONE，订单永久停在 REFUND_REQUESTED、
-- 钱锁在担保户，且资金侧没有"同单二次退款"的重投通道（只有放款可重投）。
--
-- 修法：加 unique_suffix 列并让它进入唯一索引。退款行的 suffix 取 business_event_id
-- （工单级，重放同一工单仍被唯一键挡住），其余行取 kind（保持"同订单同类型一次"的原语义）。
-- 已有数据按同一规则回填，回填后再换索引，避免旧行在窗口期撞新索引。
-- =====================================================================================

ALTER TABLE settlement_record
    ADD COLUMN unique_suffix VARCHAR(160) NOT NULL DEFAULT ''
        COMMENT '结算唯一键粒度：ESCROW_REFUND 取 business_event_id（工单级），其余取 kind'
        AFTER kind;

UPDATE settlement_record
   SET unique_suffix = CASE WHEN kind = 'ESCROW_REFUND' THEN business_event_id ELSE kind END;

ALTER TABLE settlement_record
    DROP INDEX uk_settlement_unique_key,
    ADD UNIQUE KEY uk_settlement_scope (tenant_id, aggregate_id, kind, unique_suffix);
