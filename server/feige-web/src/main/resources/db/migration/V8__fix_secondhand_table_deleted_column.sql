-- ============================================
-- V8: 修复 Secondhand 表名不匹配 + 补充缺失列
-- 创建时间: 2026-07-17
-- ============================================

-- V3 误将 deleted 列加到 bbs_secondhand，实际实体表名为 bbs_second_hand_order
ALTER TABLE `bbs_second_hand_order` ADD COLUMN IF NOT EXISTS `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0=正常 1=已删除';
CREATE INDEX IF NOT EXISTS `idx_secondhand_order_deleted` ON `bbs_second_hand_order`(`deleted`);
