-- =====================================================
-- V24: AI 会话场景与用量会话归属（W4：AI 契约两条路由落地的事实前提）
-- 背景:
--   契约 AiConversationCreateRequest.scene（SUMMARY/RAG_QA/SEARCH_EXPAND/MODERATION_ASSIST）
--   与 AiUsageRecord.conversationId 此前在 ai_conversation / ai_usage_record 无列可落，
--   POST /ai/conversations 与 GET /ai/usage 只能诚实 503。
-- 内容:
--   ① ai_conversation 补 scene（会话场景）与 context_target_type/context_target_id
--      （上下文绑定事实；按目标类型收窄 RAG 的检索通道未实现前，开会话用例只接受 NONE）
--   ② ai_usage_record 补 conversation_id（用量归属会话，支撑契约必填字段）
--      并回填：经 ai_message.usage_record_id 反推 conversation_id
--   ③ idx_ai_usage_conv (conversation_id, created_at)：按会话列用量
-- 注意（V15 教训）: 全部可空、不设默认，避免存量行被非空约束打穿。
-- 幂等性: 添加/回填前经 information_schema 守卫，可重复执行。
-- =====================================================

-- ===== ① ai_conversation.scene / context_target_type / context_target_id =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_conversation' AND COLUMN_NAME = 'scene');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `ai_conversation` ADD COLUMN `scene` VARCHAR(32) NULL COMMENT ''会话场景: SUMMARY/RAG_QA/SEARCH_EXPAND/MODERATION_ASSIST''',
    'SELECT ''ai_conversation.scene already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_conversation' AND COLUMN_NAME = 'context_target_type');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `ai_conversation` ADD COLUMN `context_target_type` VARCHAR(32) NULL COMMENT ''上下文目标类型: CONTENT/COURSE/NONE''',
    'SELECT ''context_target_type already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_conversation' AND COLUMN_NAME = 'context_target_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `ai_conversation` ADD COLUMN `context_target_id` BINARY(16) NULL COMMENT ''上下文目标 id''',
    'SELECT ''context_target_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② ai_usage_record.conversation_id =====
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_usage_record' AND COLUMN_NAME = 'conversation_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `ai_usage_record` ADD COLUMN `conversation_id` BINARY(16) NULL COMMENT ''归属会话''',
    'SELECT ''ai_usage_record.conversation_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 回填: 经 ai_message.usage_record_id 反推会话（幂等：只补空值）
UPDATE ai_usage_record u
JOIN ai_message m ON m.usage_record_id = u.id
SET u.conversation_id = m.conversation_id
WHERE u.conversation_id IS NULL;

-- 按会话列用量的索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_usage_record' AND INDEX_NAME = 'idx_ai_usage_conv');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `ai_usage_record` ADD KEY `idx_ai_usage_conv` (`conversation_id`, `created_at`)',
    'SELECT ''idx_ai_usage_conv already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
