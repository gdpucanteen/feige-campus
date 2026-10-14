-- =====================================================================================
-- V87 交接"至多一条 OPEN"的唯一键修正（P1-11）：
--
-- uk_handoff_open 原定义 `(order_id, status, from_rider)`（V40）的**意图**是
-- "同单同发起骑手同时只有一条 OPEN（OFFERED）"，但键里带着 status ⇒ 约束实际覆盖
-- OFFERED / CONFIRMED / CANCELLED **三态全域**，即"同单 + 同发起人 + 同状态"全局唯一。
-- 于是同一订单、同一发起人的**第二条终态行**永远写不进去：
--
--   A 发起给 B   → row1 = (order, OFFERED,   A)
--   A 撤回       → row1 = (order, CANCELLED, A)   ✓
--   A 重新发起 C → row2 = (order, OFFERED,   A)   ✓（row1 已是 CANCELLED，键不冲突）
--   A 再次撤回   → row2 想置 (order, CANCELLED, A) → **与 row1 撞键 → MySQL ER_DUP_ENTRY**
--
-- 而把行推进到终态的那次写恰是 `compareAndSet`（UPDATE），V40 时代它**只 catch 了 insert 的
-- 重复键、没有 catch update 的** ⇒ ER_DUP_ENTRY 直接上抛成 500。
-- 契约 `ErrandHandoffView` 白纸黑字写着"status=CANCELLED 表示已撤回（撤回后可再发起新要约）"，
-- 而"再撤回"直接 500——契约承诺与实现能力脱节。
--
-- V40 是 V1~V86 全部迁移里**唯一**带 status 列的唯一键（其余唯一键都不带状态列），故此修正
-- 是本形态的孤例收口，而非系统性重设计。
--
-- 修正手法与 V44（page_release）+ V53（refund_order）**同一套**：以生成列表达"是否 OPEN"，
-- OFFERED 时为 'OPEN'、终态为 NULL；MySQL 唯一索引**不约束 NULL**，终态行因此不占键位，
-- 同一发起人的多次交接历史（多条终态行）不受影响。净效果 = 约束回到本意
-- "同单同发起骑手**至多一条** OFFERED"。
--
-- 索引名保持不变（`uk_handoff_open`），故端口/服务/适配器的 javadoc 与调用点无需改名；
-- 键列由 (order_id, status, from_rider) 变为 (order_id, from_rider, open_token)。
--
-- 纯 ALTER：无新表、无新 *_ciphertext 列，schema_catalog 不需要新登记（V21 口径）。
-- =====================================================================================

-- MySQL 惯用法：同一条 ALTER 里先 DROP 再 ADD 同名索引 = "重定义该索引"，避免两步之间
-- 出现无守卫窗口（DDL 在 MySQL 自动提交，拆两条会有中断后裸奔的风险）。
ALTER TABLE errand_handoff
    DROP INDEX uk_handoff_open,
    ADD COLUMN open_token VARCHAR(8)
        GENERATED ALWAYS AS (CASE WHEN status = 'OFFERED' THEN 'OPEN' ELSE NULL END) STORED
        COMMENT '交接是否 OPEN 的判别列：OFFERED→OPEN，终态→NULL；供 uk_handoff_open 表达"至多一条 OPEN"',
    ADD UNIQUE KEY uk_handoff_open (order_id, from_rider, open_token);
