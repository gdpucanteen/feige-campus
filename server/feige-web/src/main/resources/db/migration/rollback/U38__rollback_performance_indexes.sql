-- =====================================================
-- U38: 回滚 V38（性能审计索引补齐）
-- 内容:
--   ① 删除 V38 创建的全部二级索引（逐个幂等探测，不存在则跳过）；
--   ② 恢复被 V38 去重删除的 idx_comment_content_main(contentId, isMain, commentState)
--      （V10 原有索引，幂等重建）；
--   ③ bbs_remind / bbs_score_record 基线表【保留不删】— V38 后可能已承载运行数据，
--      删表会丢数据；如确认需删表请人工执行。
-- 幂等性: 全部经 information_schema 检查后 PREPARE/EXECUTE，可重复执行。
-- =====================================================

-- ===== B-1 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_reply_state_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_comment` DROP INDEX `idx_comment_reply_state_time`',
    'SELECT ''idx_comment_reply_state_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-2（删 4 列版） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_content_main_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_comment` DROP INDEX `idx_comment_content_main_time`',
    'SELECT ''idx_comment_content_main_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 恢复 V10 的 idx_comment_content_main =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_content_main');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_comment` ADD INDEX `idx_comment_content_main` (`contentId`, `isMain`, `commentState`)',
    'SELECT ''idx_comment_content_main already exists, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-3 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_chat' AND INDEX_NAME = 'idx_chat_user_chater_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_chat` DROP INDEX `idx_chat_user_chater_time`',
    'SELECT ''idx_chat_user_chater_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-4 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_chat' AND INDEX_NAME = 'idx_chat_user_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_chat` DROP INDEX `idx_chat_user_time`',
    'SELECT ''idx_chat_user_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-5 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_remind' AND INDEX_NAME = 'idx_remind_user_state');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_remind` DROP INDEX `idx_remind_user_state`',
    'SELECT ''idx_remind_user_state not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_remind' AND INDEX_NAME = 'idx_remind_user_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_remind` DROP INDEX `idx_remind_user_time`',
    'SELECT ''idx_remind_user_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-6 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_pay_number');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_errand_order` DROP INDEX `idx_errand_pay_number`',
    'SELECT ''idx_errand_pay_number not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-7 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND INDEX_NAME = 'idx_secondhand_school_state_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_second_hand_order` DROP INDEX `idx_secondhand_school_state_time`',
    'SELECT ''idx_secondhand_school_state_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-8 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_school_state_public_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_errand_order` DROP INDEX `idx_errand_school_state_public_time`',
    'SELECT ''idx_errand_school_state_public_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_pub_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_errand_order` DROP INDEX `idx_errand_pub_time`',
    'SELECT ''idx_errand_pub_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_app_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_errand_order` DROP INDEX `idx_errand_app_time`',
    'SELECT ''idx_errand_app_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-9 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_pay_record' AND INDEX_NAME = 'idx_pay_state_type_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_pay_record` DROP INDEX `idx_pay_state_type_time`',
    'SELECT ''idx_pay_state_type_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-10 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND INDEX_NAME = 'idx_signupinfo_user_time');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_signupinfo` DROP INDEX `idx_signupinfo_user_time`',
    'SELECT ''idx_signupinfo_user_time not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-11 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND INDEX_NAME = 'idx_user_nickName');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_user` DROP INDEX `idx_user_nickName`',
    'SELECT ''idx_user_nickName not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== B-12 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_like_record' AND INDEX_NAME = 'idx_like_content_type');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `bbs_like_record` DROP INDEX `idx_like_content_type`',
    'SELECT ''idx_like_content_type not found, skip'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
