-- =====================================================
-- V38: 性能审计索引补齐（dim-performance.md B 表全量落地）
-- 背景:
--   ① 子评论查询 WHERE replyCommentId=? 在 V1~V37 无任何索引（A-P0-1）；
--   ② 历史索引迁移（V19/V24）使用 MySQL 8.4 不支持的语法且引用错误列/表，
--      宣称的索引实际存在性不可信（A-P0-2，已由 V7/V10/V19/V24 等文件原地修复语法，
--      已有环境执行本次改动需先 flyway:repair 重算 checksum）；
--   ③ 支付对账任务按 order_pay_number 反查跑腿单无索引（A-P0-3，配套
--      PaymentServiceImpl.reconcileErrandFulfillment 的时间窗+分批改造）；
--   ④ 通知列表/未读 count（30s 轮询）缺复合索引（A-P1-8 / B-5）。
-- 内容:
--   ① bbs_remind / bbs_score_record 基线快照建表（两表在 V1~V37 无任何 CREATE TABLE，
--      新环境 Flyway 建不出来，audit C-8 灾备盲区；列定义对齐
--      Remind.java / ScoreRecord.java 实体，已存在则跳过）；
--   ② B 表 12 条索引全部落地（每条先经 information_schema 守卫，可重复执行）。
-- 覆盖 queries:
--   B-1  /v1/comment/child/{id} 子评论
--   B-2  评论主列表（默认/热评排序，含 createTime 尾列消除 filesort）
--   B-3  私信 pageMessages / markAsRead / deleteConversation（真实列名为 chaterId）
--   B-4  会话列表窗口查询（userId + createTime 有序扫描）
--   B-5  通知列表 / 未读 count / 全部已读
--   B-6  支付回调/对账按 order_pay_number 反查跑腿单
--   B-7  二手市场列表消除 filesort
--   B-8  接单大厅 + 我的发布/接单排序
--   B-9  支付补偿/对账任务扫描列（payState, orderType, createTime）
--   B-10 我的活动（报名表按 userId 反查）
--   B-11 @提及按昵称精确查询
--   B-12 点赞同步对账按 content_id+record_type 整组读取
-- 幂等性: 全部经 information_schema 检查后 PREPARE/EXECUTE（V32/V34/V37 同款模式）。
-- 回滚: rollback/U38__rollback_performance_indexes.sql（仅删索引并恢复被去重的
--       idx_comment_content_main；①的基线表保留 — 可能已承载运行数据）。
-- =====================================================

-- ===== ① 基线快照: bbs_remind（通知/提醒，列对齐 Remind.java） =====
CREATE TABLE IF NOT EXISTS `bbs_remind` (
    `id` VARCHAR(32) NOT NULL COMMENT '主键ID(UUID)',
    `userId` VARCHAR(32) NOT NULL COMMENT '接收者用户ID',
    `type` INT DEFAULT 0 COMMENT '类型: 0赞帖子 1赞评论 2关注 3私信 4回复帖子 5回复评论 6码住 7悬赏 8跑腿 9跨校赞 10跨校评论',
    `state` INT DEFAULT 0 COMMENT '状态: 0未读 1已读',
    `fromUserId` VARCHAR(32) DEFAULT NULL COMMENT '触发者用户ID',
    `relateId` VARCHAR(32) DEFAULT NULL COMMENT '关联对象ID',
    `readTime` DATETIME DEFAULT NULL COMMENT '已读时间',
    `createTime` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updateTime` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='通知/提醒表';

-- ===== ① 基线快照: bbs_score_record（积分流水，列对齐 ScoreRecord.java） =====
CREATE TABLE IF NOT EXISTS `bbs_score_record` (
    `id` INT NOT NULL AUTO_INCREMENT COMMENT '主键ID(自增)',
    `user_id` VARCHAR(32) NOT NULL COMMENT '用户ID',
    `action_type` INT DEFAULT 0 COMMENT '动作类型',
    `related_id` VARCHAR(32) DEFAULT NULL COMMENT '关联对象ID',
    `change_num` INT DEFAULT 0 COMMENT '积分变动值',
    `new_score` INT DEFAULT NULL COMMENT '变动后积分',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_score_record_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='积分记录表';

-- ===== ② B-1: bbs_comment(replyCommentId, commentState, createTime) — 子评论查询（必缺，A-P0-1） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_reply_state_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_comment` ADD INDEX `idx_comment_reply_state_time` (`replyCommentId`, `commentState`, `createTime`)',
    'SELECT ''idx_comment_reply_state_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-2: bbs_comment(contentId, isMain, commentState, createTime) — 评论主列表（消除 filesort） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_content_main_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_comment` ADD INDEX `idx_comment_content_main_time` (`contentId`, `isMain`, `commentState`, `createTime`)',
    'SELECT ''idx_comment_content_main_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 去重: 4 列版本已建则删除 V10 的 3 列旧索引（前缀完全被覆盖，减少热表写放大）
SET @idx4_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_content_main_time');
SET @idx3_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_content_main');
SET @sql = IF(@idx4_exists > 0 AND @idx3_exists > 0,
    'ALTER TABLE `bbs_comment` DROP INDEX `idx_comment_content_main`',
    'SELECT ''idx_comment_content_main drop skipped'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 去重: 遗留环境若存在 V19 原版的 idx_comment_contentId_isMain（与上同列），一并删除
SET @idx_legacy_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_comment' AND INDEX_NAME = 'idx_comment_contentId_isMain');
SET @sql = IF(@idx4_exists > 0 AND @idx_legacy_exists > 0,
    'ALTER TABLE `bbs_comment` DROP INDEX `idx_comment_contentId_isMain`',
    'SELECT ''idx_comment_contentId_isMain drop skipped'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-3: bbs_chat(userId, chaterId, createTime) — 私信分页/已读/删会话（必缺；列名 chaterId 见 V1） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_chat' AND INDEX_NAME = 'idx_chat_user_chater_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_chat` ADD INDEX `idx_chat_user_chater_time` (`userId`, `chaterId`, `createTime`)',
    'SELECT ''idx_chat_user_chater_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-4: bbs_chat(userId, createTime) — 会话列表窗口查询 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_chat' AND INDEX_NAME = 'idx_chat_user_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_chat` ADD INDEX `idx_chat_user_time` (`userId`, `createTime`)',
    'SELECT ''idx_chat_user_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-5: bbs_remind(userId, state) + (userId, createTime) — 通知列表/未读 count（30s 轮询） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_remind' AND INDEX_NAME = 'idx_remind_user_state');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_remind` ADD INDEX `idx_remind_user_state` (`userId`, `state`)',
    'SELECT ''idx_remind_user_state already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_remind' AND INDEX_NAME = 'idx_remind_user_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_remind` ADD INDEX `idx_remind_user_time` (`userId`, `createTime`)',
    'SELECT ''idx_remind_user_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-6: bbs_errand_order(order_pay_number) — 支付回调/对账反查（必缺，A-P0-3） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_pay_number');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_errand_order` ADD INDEX `idx_errand_pay_number` (`order_pay_number`)',
    'SELECT ''idx_errand_pay_number already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-7: bbs_second_hand_order(school_id, order_state, update_time) — 市场列表消除 filesort =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_second_hand_order' AND INDEX_NAME = 'idx_secondhand_school_state_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_second_hand_order` ADD INDEX `idx_secondhand_school_state_time` (`school_id`, `order_state`, `update_time`)',
    'SELECT ''idx_secondhand_school_state_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-8: bbs_errand_order 接单大厅 + 我的发布/接单排序 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_school_state_public_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_errand_order` ADD INDEX `idx_errand_school_state_public_time` (`school_id`, `order_state`, `is_public`, `create_time`)',
    'SELECT ''idx_errand_school_state_public_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_pub_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_errand_order` ADD INDEX `idx_errand_pub_time` (`publisher_id`, `create_time`)',
    'SELECT ''idx_errand_pub_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_errand_order' AND INDEX_NAME = 'idx_errand_app_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_errand_order` ADD INDEX `idx_errand_app_time` (`applicant_id`, `create_time`)',
    'SELECT ''idx_errand_app_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-9: bbs_pay_record(payState, orderType, createTime) — 支付补偿/对账任务扫描列 =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_pay_record' AND INDEX_NAME = 'idx_pay_state_type_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_pay_record` ADD INDEX `idx_pay_state_type_time` (`payState`, `orderType`, `createTime`)',
    'SELECT ''idx_pay_state_type_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-10: bbs_signupinfo(userId, create_time) — 我的活动（必缺；列名对齐 V32 DDL） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_signupinfo' AND INDEX_NAME = 'idx_signupinfo_user_time');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_signupinfo` ADD INDEX `idx_signupinfo_user_time` (`userId`, `create_time`)',
    'SELECT ''idx_signupinfo_user_time already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-11: bbs_user(nickName) — @提及精确查询（承接 V19 原意图，同名幂等） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_user' AND INDEX_NAME = 'idx_user_nickName');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_user` ADD INDEX `idx_user_nickName` (`nickName`)',
    'SELECT ''idx_user_nickName already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ===== ② B-12: bbs_like_record(content_id, record_type) — 点赞对账整组读取（避免回表过滤） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_like_record' AND INDEX_NAME = 'idx_like_content_type');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `bbs_like_record` ADD INDEX `idx_like_content_type` (`content_id`, `record_type`)',
    'SELECT ''idx_like_content_type already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- =====================================================
-- 说明:
-- 1. 全部索引为普通二级索引，不改任何业务语义；重复执行输出 "already exists"。
-- 2. ①的基线快照仅在新环境缺表时创建；已有遗留表的环境 CREATE TABLE IF NOT EXISTS
--    不生效，列结构以遗留表为准（如缺列属 audit C-8 遗留库治理范畴，另行人工处理）。
-- 3. idx_comment_content_main / idx_comment_contentId_isMain 的删除以
--    idx_comment_content_main_time 创建成功为前提（见上方守卫），回滚见 U38。
-- =====================================================
