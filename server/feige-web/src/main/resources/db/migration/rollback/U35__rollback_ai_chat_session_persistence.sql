-- =====================================================
-- U35: V35 回滚 — AI 会话持久化
-- 对应迁移: V35__ai_chat_session_persistence.sql
-- 内容:
--   ① 删除 bbs_ai_chat_session（新表）
--   ② 删除 bbs_ai_chat_message（新表）
-- 注意:
--   回滚将丢失全部 AI 聊天会话与消息历史，且回滚后前端会话列表/历史恢复
--   功能不可用（接口退化为仅内存态单轮聊天），仅在确认无需保留数据时执行。
-- 幂等性: 删除前经 information_schema 检查，可重复执行。
-- =====================================================

-- ===== ① 删除消息表（先删子表） =====
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ai_chat_message');
SET @sql = IF(@tbl_exists > 0,
    'DROP TABLE `bbs_ai_chat_message`',
    'SELECT ''bbs_ai_chat_message not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② 删除会话表 =====
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ai_chat_session');
SET @sql = IF(@tbl_exists > 0,
    'DROP TABLE `bbs_ai_chat_session`',
    'SELECT ''bbs_ai_chat_session not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
