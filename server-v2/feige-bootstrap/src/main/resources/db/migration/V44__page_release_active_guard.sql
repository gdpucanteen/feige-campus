-- V43: page_release 幂等守卫（低代码平台阶段五/六，工程手册 §7.1）
-- 不变式：同一 (tenant_id, template_id) 同时最多一个进行中的发布单（PENDING/RENDERING）。
-- 终态（PUBLISHED/FAILED/ROLLED_BACK）的 active_token 为 NULL，不参与唯一约束。
-- 历史数据处理：worker 从未上线，存量 PENDING/RENDERING 全部为孤儿单——统一归档为
-- ROLLED_BACK（数据转换不随 U43 回滚，见 rollback 说明）。

UPDATE page_release
SET state = 'ROLLED_BACK',
    failure_reason = 'archived by V43 idempotency guard: orphan release (no worker ever processed it)'
WHERE state IN ('PENDING', 'RENDERING');

ALTER TABLE page_release
    ADD COLUMN active_token VARCHAR(8)
        GENERATED ALWAYS AS (CASE WHEN state IN ('PENDING', 'RENDERING') THEN 'active' ELSE NULL END) STORED,
    ADD UNIQUE KEY uk_page_release_active (tenant_id, template_id, active_token);
