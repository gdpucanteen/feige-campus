-- Rollback V55：移除用户拉黑表与 schema_catalog 登记。
-- 拉黑是可逆关系事实：删表只损失"谁拉黑了谁"的记录，解除后 DM 自然恢复。
DROP TABLE IF EXISTS `user_block`;

DELETE FROM schema_catalog WHERE table_name = 'user_block';
