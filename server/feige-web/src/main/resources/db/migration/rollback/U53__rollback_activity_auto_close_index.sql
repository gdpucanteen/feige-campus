-- U53: 回滚 V53（DIMC-05 报名活动自动关闭扫描索引）— 仅恢复索引结构至 V53 前形态
--
-- 回滚内容:
--   守卫删除 sign_up_activity 索引 idx_state_deadline(state, deadline)。
--
-- 影响评估:
--   V53 仅新增该索引，未改动任何数据；回滚后自动关闭扫描退化为全表扫描（功能不受影响，
--   仅定时任务效率下降）。idx_school_state / idx_owner 为 V42 基线既有索引，不动。
--
-- 幂等性: DROP 以 information_schema 存在性为前提（V38~V52 回滚同款模式）。

SET @idx_exists = (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sign_up_activity' AND INDEX_NAME = 'idx_state_deadline');
SET @sql = IF(@idx_exists > 0,
    'ALTER TABLE `sign_up_activity` DROP INDEX `idx_state_deadline`',
    'SELECT ''idx_state_deadline not exists'' AS info');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
