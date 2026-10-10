-- =====================================================================================
-- V77 提现后台队列索引：
--
-- 管理端提现队列按 (tenant_id, kind, state) 取数（GET /api/v2/admin/withdrawals），
-- settlement_record 既有索引只覆盖 uk_settlement_event 与 (tenant_id, aggregate_id, kind)，
-- 租户级队列会退化为扫描。补一条覆盖队列谓词与游标排序的复合索引。
-- =====================================================================================

ALTER TABLE settlement_record
    ADD INDEX idx_settlement_tenant_kind_state (tenant_id, kind, state, id);
