-- Rollback for V69__moderation_sla_campus_policy.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
ALTER TABLE content
    DROP INDEX idx_content_review_due,
    DROP COLUMN review_due_at,
    DROP COLUMN machine_decision,
    DROP COLUMN machine_scanned_at,
    DROP COLUMN machine_reason;

ALTER TABLE school DROP COLUMN member_switch_policy;
