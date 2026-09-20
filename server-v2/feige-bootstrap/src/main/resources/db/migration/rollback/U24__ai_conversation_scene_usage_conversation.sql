-- =====================================================
-- U24: V24 回滚 — AI 会话场景与用量会话归属
-- 对应迁移: V24__ai_conversation_scene_usage_conversation.sql
-- 内容:
--   ① 删除 idx_ai_usage_conv
--   ② 删除 ai_usage_record.conversation_id
--   ③ 删除 ai_conversation 的 scene / context_target_type / context_target_id
-- 注意:
--   回滚后配套版本代码（AI 会话创建/用量列表）将报 Unknown column，
--   必须与 V24 对应版本的代码回滚配套执行。
-- 幂等性: 删除前经 information_schema 检查，可重复执行。
-- =====================================================

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_usage_record' AND INDEX_NAME = 'idx_ai_usage_conv');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `ai_usage_record` DROP KEY `idx_ai_usage_conv`',
    'SELECT ''idx_ai_usage_conv not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_usage_record' AND COLUMN_NAME = 'conversation_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `ai_usage_record` DROP COLUMN `conversation_id`',
    'SELECT ''ai_usage_record.conversation_id not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_conversation' AND COLUMN_NAME = 'scene');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `ai_conversation` DROP COLUMN `scene`',
    'SELECT ''ai_conversation.scene not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_conversation' AND COLUMN_NAME = 'context_target_type');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `ai_conversation` DROP COLUMN `context_target_type`',
    'SELECT ''context_target_type not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_conversation' AND COLUMN_NAME = 'context_target_id');
SET @sql = IF(@col_exists > 0,
    'ALTER TABLE `ai_conversation` DROP COLUMN `context_target_id`',
    'SELECT ''context_target_id not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
