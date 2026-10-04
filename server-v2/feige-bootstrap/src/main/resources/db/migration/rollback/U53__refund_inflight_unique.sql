-- Rollback V53：移除退款在途唯一约束及其生成列（D-B15-004）。
ALTER TABLE refund_order DROP INDEX uk_refund_inflight;
ALTER TABLE refund_order DROP COLUMN inflight_key;
