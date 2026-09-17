-- U59: 回滚 V59 —— 守卫式删除骑手收入唯一索引 uk_rider_income_order
-- 注意: V59 对历史重复收入行做的 order_id ':dup:{id}' 保全式改写不可自动还原
-- （与 U54 删除历史列值不可恢复同性质）；如需还原请依据 ':dup:' 后缀人工核对。
SET @idx_exists := (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_rider_balance_record'
      AND INDEX_NAME = 'uk_rider_income_order'
);
SET @drop_sql := IF(@idx_exists > 0,
    'ALTER TABLE `bbs_rider_balance_record` DROP INDEX `uk_rider_income_order`',
    'SELECT 1');
PREPARE drop_stmt FROM @drop_sql;
EXECUTE drop_stmt;
DEALLOCATE PREPARE drop_stmt;
