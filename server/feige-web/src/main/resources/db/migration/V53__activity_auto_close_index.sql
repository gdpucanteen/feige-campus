-- V53: DIMC-05 修复 — 报名活动自动关闭定时任务扫描索引
--      (dim-consistency E-2, docs/operations/KNOWN-ISSUES-AND-OPS.md DIMC-05 根因项)
--
-- 背景:
--   SignUpActivity 此前 state 仅创建时置 0（报名中），全系统无任何关闭/结束写点，
--   deadline 只挡新报名不挡列表曝光，活动"开始即永生"。V53 同步落地的代码侧修复:
--     - SignUpServiceImpl.autoCloseExpiredActivities: 定时扫描（每 5 分钟，ShedLock）
--       "state=0 AND deadline IS NOT NULL AND deadline <= now" 的活动，CAS 批量置 state=1；
--     - POST /v1/activity/{activityId}/close: 组织者/管理员手动关闭（CAS）。
--
-- 内容:
--   sign_up_activity 加普通索引 idx_state_deadline(state, deadline)，
--   支撑定时扫描条件 state=0 AND deadline<=now（等值列在前 + 范围列在后），
--   避免每 5 分钟全表扫描。表当前仅 idx_school_state(school_id,state) 与 idx_owner(owner_id)，
--   均无法覆盖该扫描路径。
--
-- 幂等性: DDL 经 information_schema 守卫 + PREPARE/EXECUTE（V38~V52 同款模式）。
-- 回滚:    rollback/U53__rollback_activity_auto_close_index.sql（守卫式 DROP INDEX）。
-- 代码侧:  索引缺失不阻断功能（扫描仍可走全表），仅影响定时任务效率；可先于/后于代码发布。

-- ===== sign_up_activity: (state, deadline) 扫描索引（守卫式） =====
SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sign_up_activity' AND INDEX_NAME = 'idx_state_deadline');
SET @sql = IF(@idx_exists = 0,
    'ALTER TABLE `sign_up_activity` ADD KEY `idx_state_deadline` (`state`, `deadline`)',
    'SELECT ''idx_state_deadline already exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
