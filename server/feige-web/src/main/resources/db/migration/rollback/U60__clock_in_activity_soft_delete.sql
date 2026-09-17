-- U60: 回滚 V60 —— 守卫式删除 bbs_clock_in_activity.deleted 软删列
-- 注意: 回滚后删除过的活动将重新变为可见（deleted 列数据随之丢失，不可自动恢复）。
SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_clock_in_activity'
      AND COLUMN_NAME = 'deleted'
);
SET @drop_sql := IF(@col_exists > 0,
    'ALTER TABLE `bbs_clock_in_activity` DROP COLUMN `deleted`',
    'SELECT 1');
PREPARE drop_stmt FROM @drop_sql;
EXECUTE drop_stmt;
DEALLOCATE PREPARE drop_stmt;
