-- Rollback for V36__feedback_reply_and_submission_idempotency.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：三列删除即丢弃"管理员回复了什么/何时回的"
-- 与提交幂等键两格结构化事实，写侧会撞 1054 Unknown column（JooqFeedbackTicketRepository
-- 自 V36 起显式绑这些列）。

ALTER TABLE feedback_ticket
    DROP KEY uk_feedback_idem,
    DROP COLUMN idempotency_key,
    DROP COLUMN replied_at,
    DROP COLUMN reply_ciphertext;

-- 回滚同步收回 PII 登记（与 V36 的 UPDATE 配对；对照 U15 的同款处理）。
UPDATE schema_catalog SET pii_columns = 'detail_ciphertext,contact_ciphertext'
    WHERE table_name = 'feedback_ticket';
