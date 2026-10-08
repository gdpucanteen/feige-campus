-- V53: 退款在途唯一（D-B15-002 收尾 / D-B15-004）——应用层的在途闸门
-- （RefundApplicationService 的 findInFlight 检查）存在受理并发窄窗口：两笔不同幂等键的
-- 退款同时到达时，双方都可能在对方 insert 前查库，各自通过额度校验后双双落单。
-- 数据库层兜底：生成列在在途态（REQUESTED/PROCESSING）下等于 payment_order_id、
-- 终态为 NULL；MySQL 唯一索引不约束 NULL——同一订单的在途退款由此在存储层强制唯一，
-- 终态行不占索引，同一订单的退款历史不受影响。并发输家由 insert 的 1062 翻译为
-- "已有在途退款"（与受理层闸门同一语义）。
--
-- 纯 ALTER：无新表、无新 *_ciphertext 列，schema_catalog 不需要新登记（V21 口径）。
ALTER TABLE refund_order
    ADD COLUMN inflight_key BINARY(16)
        GENERATED ALWAYS AS (CASE WHEN state IN ('REQUESTED', 'PROCESSING') THEN payment_order_id END) STORED;

CREATE UNIQUE INDEX uk_refund_inflight ON refund_order (tenant_id, inflight_key);
