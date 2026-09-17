-- =====================================================
-- V32: r02/r03/r06/r07 审计待办 DDL 收尾
-- 内容:
--   ① bbs_announcement 补 imageUrl 列（实体 Announcement.imageUrl 此前 @TableField(exist=false)）
--   ② 幂等创建实体对齐的兜底表: bbs_reward / bbs_signupinfo（两表此前无任何迁移 DDL，
--      新库缺表，直接 ALTER 会启动失败）
--   ③ 唯一索引（含存量重复数据防御性检测 — 有重复则退化为普通索引，见文末说明）:
--        bbs_reward(content_id)                 — r03 一帖一悬赏
--        bbs_signupinfo(activityId, userId)     — r03 防并发重复报名（实体列名为 camelCase）
--        bbs_hot_post_user(user_id, content_id) — r02 热帖推送 (userId,contentId) 幂等
--      注: bbs_errand_rating(order_id,rater_id) 已由 V16 uk_order_rater 覆盖；
--          bbs_topic(name) 已由 V23 uk_name 覆盖 — 均无需重复创建。
--   ④ 新表 bbs_userplate(id, user_id, plate_id, school_id, create_time, 唯一键(user_id,plate_id))
--      — r02 BUG-16: 板块关注关系落库
-- 幂等性: 列/索引存在性经 information_schema 检查后用 PREPARE/EXECUTE 执行（V20 同款模式）
-- =====================================================

-- ===== ① bbs_announcement.imageUrl =====
-- 说明: 该表现有列均为 camelCase(schoolId/sortWeight/createTime)，且 feige-service
-- Announcement 实体作者标注"DDL 增加 imageUrl 列后再改为真实映射"，故列名取 imageUrl
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_announcement' AND COLUMN_NAME = 'imageUrl');

SET @sql = IF(@col_exists = 0,
    'ALTER TABLE `bbs_announcement` ADD COLUMN `imageUrl` VARCHAR(512) DEFAULT NULL COMMENT ''公告配图URL'' AFTER `content`',
    'SELECT ''imageUrl column already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ②-1 bbs_reward 兜底建表（列对齐 Reward.java，已存在则跳过） =====
CREATE TABLE IF NOT EXISTS `bbs_reward` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `content_id` VARCHAR(32) NOT NULL COMMENT '帖子ID',
    `school_id` INT DEFAULT 0 COMMENT '学校ID',
    `user_id` VARCHAR(32) NOT NULL COMMENT '发帖用户ID',
    `reward_state` INT DEFAULT 0 COMMENT '悬赏状态',
    `reward_kind` INT DEFAULT 0 COMMENT '悬赏类型: 0=悬赏 1=抽奖',
    `reward_allocation` VARCHAR(200) DEFAULT NULL COMMENT '奖励分配(JSON)',
    `reward_number` INT DEFAULT NULL COMMENT '奖励数量',
    `answer_id` VARCHAR(32) DEFAULT NULL COMMENT '被采纳回答ID',
    `end_time` DATETIME DEFAULT NULL COMMENT '截止时间',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除',
    PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='悬赏记录表';

-- bbs_reward(content_id) 唯一索引 — 一帖一悬赏/一抽奖（r03）
-- 防御: 存在存量重复 content_id 时退化为普通索引（见文件末尾说明）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_reward' AND INDEX_NAME = 'uk_reward_content');
SET @dup_count = (SELECT COUNT(*) FROM (
    SELECT content_id FROM `bbs_reward` GROUP BY content_id HAVING COUNT(*) > 1 LIMIT 1) t);
SET @sql = IF(@idx_exists > 0,
    'SELECT ''uk_reward_content already exists'' AS info',
    IF(@dup_count = 0,
        'ALTER TABLE `bbs_reward` ADD UNIQUE KEY `uk_reward_content` (`content_id`)',
        'ALTER TABLE `bbs_reward` ADD INDEX `idx_reward_content` (`content_id`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ②-2 bbs_signupinfo 兜底建表（列对齐 SignUpInfo.java，已存在则跳过） =====
CREATE TABLE IF NOT EXISTS `bbs_signupinfo` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `activityId` VARCHAR(32) NOT NULL COMMENT '活动ID(sign_up_activity.id)',
    `userId` VARCHAR(32) NOT NULL COMMENT '报名用户ID',
    `name` VARCHAR(50) DEFAULT NULL COMMENT '姓名',
    `phone` VARCHAR(20) DEFAULT NULL COMMENT '联系电话',
    `remark` VARCHAR(500) DEFAULT NULL COMMENT '备注',
    `state` INT DEFAULT 0 COMMENT '报名状态: 0=已报名 1=签到 2=取消',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_signupinfo_activity` (`activityId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='活动报名信息表';

-- bbs_signupinfo(activityId, userId) 唯一索引 — 防并发重复报名（r03）
-- 防御: 存在存量重复 (activityId,userId) 时退化为普通索引（见文件末尾说明）
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND INDEX_NAME = 'uk_signupinfo_activity_user');
SET @dup_count = (SELECT COUNT(*) FROM (
    SELECT activityId, userId FROM `bbs_signupinfo` GROUP BY activityId, userId HAVING COUNT(*) > 1 LIMIT 1) t);
SET @sql = IF(@idx_exists > 0,
    'SELECT ''uk_signupinfo_activity_user already exists'' AS info',
    IF(@dup_count = 0,
        'ALTER TABLE `bbs_signupinfo` ADD UNIQUE KEY `uk_signupinfo_activity_user` (`activityId`, `userId`)',
        'ALTER TABLE `bbs_signupinfo` ADD INDEX `idx_signupinfo_activity_user` (`activityId`, `userId`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ③ bbs_hot_post_user(user_id, content_id) 唯一索引 — 热帖推送幂等（r02 BUG-15） =====
-- 表已由 V4 创建；防御存量重复 (user_id, content_id)，有重复则退化为普通索引
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_hot_post_user' AND INDEX_NAME = 'uk_hot_post_user_content');
SET @dup_count = (SELECT COUNT(*) FROM (
    SELECT user_id, content_id FROM `bbs_hot_post_user` GROUP BY user_id, content_id HAVING COUNT(*) > 1 LIMIT 1) t);
SET @sql = IF(@idx_exists > 0,
    'SELECT ''uk_hot_post_user_content already exists'' AS info',
    IF(@dup_count = 0,
        'ALTER TABLE `bbs_hot_post_user` ADD UNIQUE KEY `uk_hot_post_user_content` (`user_id`, `content_id`)',
        'ALTER TABLE `bbs_hot_post_user` ADD INDEX `idx_hot_post_user_content` (`user_id`, `content_id`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ④ bbs_userplate — 板块关注关系落库（r02 BUG-16） =====
CREATE TABLE IF NOT EXISTS `bbs_userplate` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `plate_id` VARCHAR(32) NOT NULL COMMENT '板块ID',
    `school_id` INT DEFAULT NULL COMMENT '学校ID',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_userplate_user_plate` (`user_id`, `plate_id`),
    KEY `idx_userplate_plate` (`plate_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户板块关注关系表';

-- 兜底: 若存量 bbs_userplate 缺少唯一键（旧环境遗留表），幂等补建
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_userplate' AND INDEX_NAME = 'uk_userplate_user_plate');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_userplate` ADD UNIQUE KEY `uk_userplate_user_plate` (`user_id`, `plate_id`)',
    'SELECT ''uk_userplate_user_plate already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =====================================================
-- 存量重复数据说明（部署后需人工核查）:
-- 若上述任一索引因存量重复数据退化为普通索引(idx_* 前缀)，
-- 说明库中已存在违反"一帖一悬赏 / 一活动一报名 / 一用户一帖一推送"语义的数据，
-- 需人工按业务规则合并去重后，手工补建对应 uk_* 唯一索引。
-- bbs_reward 补充: 表含 deleted 逻辑删除列，唯一约束以 content_id 全行计 —
-- 软删除后同帖重建悬赏会触发 DuplicateKeyException，如业务需要"删后重建"，
-- 应改为删除物理行或调整唯一键为 (content_id, deleted_state)（待主控决策）。
-- =====================================================
