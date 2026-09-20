-- =====================================================================================
-- V21 errand_order.paid_at 补列（P0：跑腿单在真 MySQL 上读写全灭的根因修复）
--
-- 缺陷：JooqErrandOrderRepository 自落地起即把 errand_order.paid_at 用于 COLUMNS 投影
-- （findById/findByOrderNo/findPageByParty/四个超时扫描）、insert 与 compareAndSet
-- 全链路，但该列在既有全部迁移中不存在：V1 建表无此列，V14 A2 段给 errand_order
-- 补聚合时间线列时漏了它（V14 A1 段给 secondhand_order 加了 paid_at，见
-- V14__commerce_state_machine_persistence.sql:26）。真库上一律 1054 Unknown column，
-- 跑腿单的读和写在真 MySQL 上是死的。
-- CommercePartyPagingCursorIT.errandPartyPagingWalksCursorWithoutDupOrLoss 已实证
-- 该缺陷，本迁移修复后该用例解除挂起。
--
-- 列型对齐 secondhand_order.paid_at：DATETIME(6) NULL。
-- 可空且不回填：paid_at 是"何时付款"的事实时间戳，历史行要么确实未付款
-- （payment_state 非 PAID，NULL 即真值），要么付款事实发生在引入该列之前、
-- 无从考证精确时刻——编造回填值比留空更假。沿用 V15 教训：新列一律 NULLable
-- 使历史行保持可读，不设非空约束。
-- 位置：AFTER accept_deadline_at，落在 accepted_at 之前，与聚合
-- Timeline(createdAt, paidAt, acceptedAt, ...) 的时间顺序一致。
-- 无新表、无新 *_ciphertext 列：schema_catalog 不需要新登记（同 V13/V20 口径）。
-- =====================================================================================

ALTER TABLE errand_order
    ADD COLUMN paid_at DATETIME(6) NULL COMMENT '付款时间戳；NULL 表示尚未付款或历史行无此事实' AFTER accept_deadline_at;
