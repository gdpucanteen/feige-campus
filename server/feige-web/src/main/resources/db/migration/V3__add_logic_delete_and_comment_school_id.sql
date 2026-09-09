-- V3: 全局逻辑删除列 + bbs_comment 补 school_id 列
-- ============================================================
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` / `CREATE INDEX IF NOT EXISTS`
-- 语法，MySQL 8.4（docker-compose 部署版本）不支持，全新安装 Flyway 必失败。
-- 现原地改写为项目 V32~V37 的 information_schema 探测 + PREPARE/EXECUTE 幂等风格。
-- 目标表分两类:
--   · V1 基线已保证存在的表 → 仅做列/索引存在性探测；
--   · V1 无建表的遗留表（bbs_inform/bbs_task_order/bbs_secondhand 等，DDL 见
--     audit C-8 登记）→ 先探测表存在性，表不存在则跳过（新环境该表由后续
--     版本或运维基线补齐，跳过不阻塞迁移链）。
-- 另修复原文件回填 UPDATE 的列名错误: bbs_comment/bbs_content 实际为 camelCase
-- 列（contentId/schoolId，V1 基线），原 `content_id`/`ct.school_id` 在任何环境都不存在。

-- ===== 1. 为业务表添加 deleted 列（逻辑删除标记，0=未删除, 1=已删除） =====

-- 帖子/内容相关
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE bbs_content ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
    'SELECT ''bbs_content.deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE bbs_comment ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
    'SELECT ''bbs_comment.deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_plate' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE bbs_plate ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
    'SELECT ''bbs_plate.deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_inform 为遗留表（无迁移 DDL），表存在才补列
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_inform');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_inform' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_inform table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_inform ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_inform.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 跑腿/任务相关
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE bbs_errand_order ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
    'SELECT ''bbs_errand_order.deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_task_order');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_task_order' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_task_order table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_task_order ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_task_order.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_task_order_applicant');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_task_order_applicant' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_task_order_applicant table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_task_order_applicant ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_task_order_applicant.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 二手交易相关（注意: 实体表名为 bbs_second_hand_order，bbs_secondhand 为遗留表名，
-- 后者表存在才补列；bbs_second_hand_order.deleted 由 V8 补齐）
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_secondhand table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_secondhand ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_secondhand.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand_chat');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand_chat' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_secondhand_chat table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_secondhand_chat ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_secondhand_chat.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 组局相关
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE bbs_party ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
    'SELECT ''bbs_party.deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party_join' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE bbs_party_join ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
    'SELECT ''bbs_party_join.deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party_kind');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party_kind' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_party_kind table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_party_kind ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_party_kind.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 抽奖相关
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_activity');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_activity' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_lottery_activity table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_lottery_activity ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_lottery_activity.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_prize');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_prize' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_lottery_prize table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_lottery_prize ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_lottery_prize.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_lottery_participant' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_lottery_participant table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_lottery_participant ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_lottery_participant.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 评分相关
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_rating_category');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_rating_category' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_rating_category table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_rating_category ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_rating_category.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_rating_object');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_rating_object' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_rating_object table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_rating_object ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_rating_object.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user_rating');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user_rating' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_user_rating table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_user_rating ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_user_rating.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 报名活动
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_sign_up_activity');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_sign_up_activity' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_sign_up_activity table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_sign_up_activity ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_sign_up_activity.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 课表（V1 未建表，V17 补建；此处表存在才补列）
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_course_table');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_course_table' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_course_table table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_course_table ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_course_table.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 悬赏（V1 未建表，V32 补建；此处表存在才补列）
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_reward');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_reward' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_reward table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_reward ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_reward.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 投票
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_vote');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_vote' AND COLUMN_NAME = 'deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_vote table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE bbs_vote ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT ''逻辑删除: 0=正常 1=已删除''',
        'SELECT ''bbs_vote.deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 2. 为 bbs_comment 补充 school_id 列（多租户隔离） =====
-- bbs_comment 原表无 school_id 列，需通过 contentId 关联 bbs_content.schoolId 回填
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND COLUMN_NAME = 'school_id');
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE bbs_comment ADD COLUMN school_id INT NOT NULL DEFAULT 0 COMMENT ''学校ID(多租户)''',
    'SELECT ''bbs_comment.school_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 回填已有评论的 school_id（通过关联 bbs_content 表）
-- 修复: 两表实际列名为 camelCase（contentId/schoolId，V1 基线），原 content_id/school_id 列不存在
UPDATE bbs_comment c
INNER JOIN bbs_content ct ON c.contentId = ct.contentId
SET c.school_id = ct.schoolId
WHERE c.school_id = 0;

-- 添加索引以便多租户查询
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_school_id');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE bbs_comment ADD INDEX idx_comment_school_id (school_id)',
    'SELECT ''idx_comment_school_id already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== 3. 为关键业务表添加 deleted 索引（提升逻辑删除查询性能） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_content' AND INDEX_NAME = 'idx_content_deleted');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE bbs_content ADD INDEX idx_content_deleted (deleted)',
    'SELECT ''idx_content_deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_deleted');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE bbs_errand_order ADD INDEX idx_errand_deleted (deleted)',
    'SELECT ''idx_errand_deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- bbs_secondhand 为遗留表名（实体实际为 bbs_second_hand_order，见 V8），表存在才建索引
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand');
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_secondhand' AND INDEX_NAME = 'idx_secondhand_deleted');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_secondhand table not found, skipped'' AS info',
    IF(@idx_exists = 0,
        'ALTER TABLE bbs_secondhand ADD INDEX idx_secondhand_deleted (deleted)',
        'SELECT ''idx_secondhand_deleted already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_party' AND INDEX_NAME = 'idx_party_deleted');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE bbs_party ADD INDEX idx_party_deleted (deleted)',
    'SELECT ''idx_party_deleted already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
