-- 非空时拒绝回滚，保留执行证据；空表加约束后阻止并发新写再拆表。
ALTER TABLE errand_action_receipt
    ADD CONSTRAINT chk_errand_action_receipt_empty CHECK (order_id IS NULL) ENFORCED;
DROP TABLE IF EXISTS `errand_action_receipt`;
DELETE FROM schema_catalog WHERE table_name = 'errand_action_receipt';
