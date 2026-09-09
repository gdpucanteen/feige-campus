-- =====================================================
-- V35: AI 助手 P0 能力补齐 — 会话持久化 + 多轮上下文支撑
-- （对标 pm-ai-schedule-misc.md P0-1/P0-2）
-- 内容:
--   ① 新表 bbs_ai_chat_session — AI 聊天会话（P0-2）
--      背景: 此前 AI 聊天消息仅前端内存态，退出页面即全部丢失，无历史列表。
--      本表为会话事实源；首条用户消息前 20 字自动生成为会话标题。
--   ② 新表 bbs_ai_chat_message — 会话消息（P0-2/P0-1）
--      流式聊天完成后异步落库 user/assistant 两条消息（落库失败不影响聊天响应）；
--      每会话消息总量上限 200 条（应用层截断最旧），支撑多轮上下文
--      （Coze 请求组装最近 10 条历史 additional_messages，见 CozeServiceImpl）。
--      user_id 冗余存储，用于归属校验与审计双保险。
-- 幂等性: 建表 CREATE TABLE IF NOT EXISTS；索引经information_schema 检查后
--         用 PREPARE/EXECUTE 执行，可重复执行。
-- 回滚: rollback/U35__rollback_ai_chat_session_persistence.sql
-- =====================================================

-- ===== ① bbs_ai_chat_session — AI 聊天会话 =====
CREATE TABLE IF NOT EXISTS `bbs_ai_chat_session` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '所属用户ID',
    `title` VARCHAR(64) NOT NULL DEFAULT '新对话' COMMENT '会话标题(默认"新对话"，首条消息后取前20字)',
    `school_id` INT NOT NULL DEFAULT 0 COMMENT '学校ID(创建时取自JWT, 0=未知)',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近活跃时间(列表排序键)',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`id`),
    KEY `idx_ai_chat_session_user_update` (`user_id`, `update_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI聊天会话表';

-- 索引兜底: 若存量表缺索引（旧环境遗留），幂等补建
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ai_chat_session'
      AND INDEX_NAME = 'idx_ai_chat_session_user_update');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_ai_chat_session` ADD INDEX `idx_ai_chat_session_user_update` (`user_id`, `update_time`)',
    'SELECT ''idx_ai_chat_session_user_update already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② bbs_ai_chat_message — 会话消息 =====
CREATE TABLE IF NOT EXISTS `bbs_ai_chat_message` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(雪花)',
    `session_id` VARCHAR(32) NOT NULL COMMENT '会话ID(bbs_ai_chat_session.id)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '冗余用户ID(归属校验/审计)',
    `role` VARCHAR(16) NOT NULL COMMENT '角色: user/assistant',
    `content` TEXT NOT NULL COMMENT '消息内容(user≤2000字, assistant为完整回复)',
    `tokens` INT NOT NULL DEFAULT 0 COMMENT 'token数(assistant记录当轮usage, 未知为0)',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_ai_chat_message_session_create` (`session_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI聊天消息表';

-- 索引兜底: 幂等补建（同上防御逻辑）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_ai_chat_message'
      AND INDEX_NAME = 'idx_ai_chat_message_session_create');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_ai_chat_message` ADD INDEX `idx_ai_chat_message_session_create` (`session_id`, `create_time`)',
    'SELECT ''idx_ai_chat_message_session_create already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =====================================================
-- 说明:
-- 1. 会话软删（deleted=1），消息行保留（每会话≤200条，体量可控），
--    会话删除后消息随会话过滤不可达，不做级联物理清理。
-- 2. 多轮上下文选型: 不透传 Coze conversation_id（Coze 侧历史有保留期且与
--    本地会话恢复/删除语义难对齐），改为每次请求读本地消息表最近 10 条
--    组装 additional_messages，会话切换/恢复/清理均以本地库为唯一事实源。
-- 3. tokens: Coze v3 conversation.chat.completed 事件的 usage.token_count，
--    缺失时为 0；user 消息恒为 0。
-- =====================================================
