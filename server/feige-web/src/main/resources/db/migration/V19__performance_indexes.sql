-- ============================================
-- V19: 性能优化索引 — 高频查询场景覆盖
-- S1: 为高频查询路径添加复合索引，减少全表扫描
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD INDEX IF NOT EXISTS` 语法，MySQL 8.4 不支持，
-- 全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的 information_schema 探测 +
-- PREPARE/EXECUTE 幂等风格（索引名与列组合不变）。
-- 同时修复原文件对不存在列/表的引用（dim-performance 审计 P0-2）:
--   ① 原第 23 行 idx_chat_receiver_isRead(receiverId, isRead) — bbs_chat 无 isRead 列
--      （实际为 state，V1 基线: 1=未读 2=已读），且代码无按 receiverId 查询路径 → 删除；
--      私信真实谓词 userId+chaterId 的索引由 V38(B-3/B-4) 补齐。
--   ② 原第 26 行 bbs_like_record(userId, contentId) — 该表实际列名为 snake_case
--      user_id/content_id（V14），camelCase 列不存在；且 V14 的 uk_user_content_type
--      (user_id, content_id, record_type) 前缀已覆盖"按用户+内容"查询 → 删除。
--   ③ 原第 29 行 bbs_remind(receiverId, type, isRead) — bbs_remind 在 V1~V37 无任何
--      建表迁移（遗留表不受版本控制），且实际列为 userId/state（Remind.java），
--      receiverId/isRead 均不存在 → 删除；通知索引由 V38(B-5) 按真实列补齐。
--   ④ 原第 35 行 bbs_collect — 全库无建表迁移、代码未使用（收藏实际存
--      bbs_like_record(recordType=1)）→ 删除。
--   ⑤ 原第 16 行 idx_comment_contentId_isMain(contentId, isMain, commentState) 与
--      V10 idx_comment_content_main 完全同列重复 → 去重不建；含 createTime 尾列的
--      4 列版本由 V38(B-2) 统一覆盖。
-- ============================================

-- 内容表: 首页推荐按 板块+时间 排序
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_plate_createTime');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_content` ADD INDEX `idx_content_plate_createTime` (`plateId`, `createTime`)',
    'SELECT ''idx_content_plate_createTime already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 内容表: 用户帖子列表按 userId+时间
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_userId_createTime');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_content` ADD INDEX `idx_content_userId_createTime` (`userId`, `createTime`)',
    'SELECT ''idx_content_userId_createTime already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 内容表: 按点赞数排序（热门推荐）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_upNum_createTime');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_content` ADD INDEX `idx_content_upNum_createTime` (`upNum`, `createTime`)',
    'SELECT ''idx_content_upNum_createTime already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 内容表: 按状态+创建时间（管理后台审核列表）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_state_createTime');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_content` ADD INDEX `idx_content_state_createTime` (`contentState`, `createTime`)',
    'SELECT ''idx_content_state_createTime already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 评论表: 按内容ID+是否主评论（评论列表查询）
-- 与 V10 idx_comment_content_main 同列重复，去重不建；4 列版本(含 createTime 尾列)见 V38(B-2)

-- 评论表: 按用户ID+时间（用户评论列表）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_userId_createTime');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_comment` ADD INDEX `idx_comment_userId_createTime` (`userId`, `createTime`)',
    'SELECT ''idx_comment_userId_createTime already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 聊天消息表: 按发送者+接收者+时间（聊天记录分页；senderId/receiverId 列由 V1 基线保证）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_chat' AND INDEX_NAME = 'idx_chat_sender_receiver_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_chat` ADD INDEX `idx_chat_sender_receiver_time` (`senderId`, `receiverId`, `createTime`)',
    'SELECT ''idx_chat_sender_receiver_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 聊天消息表: 原 idx_chat_receiver_isRead(receiverId, isRead) 已删除 —
-- bbs_chat 无 isRead 列（实际为 state），私信索引按真实谓词由 V38(B-3/B-4) 补齐

-- 点赞记录表: 原 idx_like_user_content(userId, contentId) 已删除 —
-- 实际列为 snake_case 且 V14 uk_user_content_type 前缀已覆盖，点赞对账索引见 V38(B-12)

-- 提醒表: 原 idx_remind_receiver_type_read 已删除 —
-- bbs_remind 无迁移 DDL 且实际列为 userId/state，通知索引由 V38(B-5) 补齐

-- 用户表: 按昵称搜索（模糊查询优化 / @提及精确查询）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND INDEX_NAME = 'idx_user_nickName');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_user` ADD INDEX `idx_user_nickName` (`nickName`)',
    'SELECT ''idx_user_nickName already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 收藏表: 原 bbs_collect 索引已删除 — 全库无该表且代码未使用（收藏=bbs_like_record record_type=1）
