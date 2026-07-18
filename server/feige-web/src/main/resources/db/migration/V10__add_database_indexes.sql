-- ============================================
-- V10: 核心表数据库索引优化 (P5-P7)
-- 创建时间: 2026-07-17
-- 来源: 执行计划第十二章 性能&数据库优化
-- ============================================

-- P5: bbs_content 核心查询索引
CREATE INDEX IF NOT EXISTS `idx_content_school_state_time` ON `bbs_content`(`schoolId`, `contentState`, `createTime`);
CREATE INDEX IF NOT EXISTS `idx_content_user_id` ON `bbs_content`(`userId`);

-- P6: bbs_errand_order 核心查询索引
CREATE INDEX IF NOT EXISTS `idx_errand_school_state` ON `bbs_errand_order`(`school_id`, `order_state`);
CREATE INDEX IF NOT EXISTS `idx_errand_pub_state` ON `bbs_errand_order`(`publisher_id`, `order_state`);
CREATE INDEX IF NOT EXISTS `idx_errand_app_state` ON `bbs_errand_order`(`applicant_id`, `order_state`);

-- P7: bbs_comment / bbs_party 核心查询索引
CREATE INDEX IF NOT EXISTS `idx_comment_content_main` ON `bbs_comment`(`contentId`, `isMain`, `commentState`);
CREATE INDEX IF NOT EXISTS `idx_party_school_status` ON `bbs_party`(`school_id`, `status`);
CREATE INDEX IF NOT EXISTS `idx_party_user_id` ON `bbs_party`(`user_id`);
