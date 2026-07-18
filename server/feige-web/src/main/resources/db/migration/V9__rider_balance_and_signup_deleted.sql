-- ============================================
-- V9: 骑手余额字段 + SignUpActivity 软删除列
-- 创建时间: 2026-07-17
-- ============================================

-- 2.3修复: 为跑腿骑手表添加余额字段（V2中被注释掉，此处补上）
ALTER TABLE `bbs_errand_rider` ADD COLUMN IF NOT EXISTS `balance` DECIMAL(10,2) DEFAULT 0.00 COMMENT '可用余额';
ALTER TABLE `bbs_errand_rider` ADD COLUMN IF NOT EXISTS `total_income` DECIMAL(10,2) DEFAULT 0.00 COMMENT '累计收入';
ALTER TABLE `bbs_errand_rider` ADD COLUMN IF NOT EXISTS `total_orders` INT DEFAULT 0 COMMENT '累计完成订单数';
ALTER TABLE `bbs_errand_rider` ADD COLUMN IF NOT EXISTS `rating` DOUBLE DEFAULT 5.0 COMMENT '骑手评分';

-- 2.4修复: SignUpActivity 表添加软删除列（17个实体中唯一缺失deleted字段的）
ALTER TABLE `sign_up_activity` ADD COLUMN IF NOT EXISTS `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
CREATE INDEX IF NOT EXISTS `idx_signup_activity_deleted` ON `sign_up_activity`(`deleted`);
