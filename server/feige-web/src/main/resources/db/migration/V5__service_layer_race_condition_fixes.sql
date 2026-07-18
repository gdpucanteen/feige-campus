-- ============================================
-- V5: 服务层竞态条件修复
-- 创建时间: 2026-07-16
-- 修复项: S6(关注唯一约束), S7(报名名额原子计数)
-- ============================================

-- ============================================
-- S6: 关注关系唯一约束 — 防止并发重复关注
-- ============================================
CREATE UNIQUE INDEX IF NOT EXISTS uk_focus_uid_tid 
    ON bbs_focus(uid, tid);

-- ============================================
-- S7: 报名活动当前报名人数字段 — 原子名额控制
-- ============================================
ALTER TABLE `sign_up_activity` ADD COLUMN IF NOT EXISTS `current_count` INT NOT NULL DEFAULT 0 COMMENT '当前已报名人数(原子计数)';

-- 初始化 current_count 为已有有效报名数
UPDATE `sign_up_activity` a 
SET a.current_count = (
    SELECT COUNT(*) FROM `bbs_signupinfo` s 
    WHERE s.activityId = a.id AND s.state IN (0, 1)
)
WHERE a.current_count = 0;
