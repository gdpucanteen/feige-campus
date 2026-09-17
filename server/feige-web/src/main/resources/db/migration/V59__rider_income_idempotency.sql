-- V59: 骑手收入结算幂等加固（审计 P0-2 配套）
-- 背景: addIncome 无"该订单已结算"标记，"确认完成→申诉→仲裁继续履行"/"管理端状态回退后再次
-- 确认完成"等路径可对同一订单重复入账（骑手同单得 2×orderCost）。应用层已按 orderId 幂等跳过
-- （WalletServiceImpl.addIncome），本迁移在 DB 层加唯一索引兜住并发竞态。
-- 策略对齐 V50/V30 先例: 先处理存量重复行，再加守卫式唯一索引；幂等可重入。
-- 注意: 历史重复收入本身即"双重结算"证据，不做删除也不自动调账——仅把较旧行的 order_id
-- 改写为 "原id:dup:行id" 以让位唯一索引，资金纠错按 docs/operations/KNOWN-ISSUES-AND-OPS.md 第 2 节人工 SOP 处理。
-- 回滚: rollback/U59__rider_income_idempotency.sql（守卫删索引；:dup: 改写行不可自动还原）。

-- 1) 存量重复检测与保全式改写: 同 (order_id, change_type) 保留最新一行(id 最大)，
--    其余行 order_id 追加 ":dup:{id}" 后缀（order_id 为 NULL 的提现/调整类流水不受影响；
--    不同 change_type 同单属合法流转如收入+退款扣除，不在去重范围）
SET @dup_count := (
    SELECT COUNT(*) FROM (
        SELECT 1 FROM `bbs_rider_balance_record`
        WHERE order_id IS NOT NULL
        GROUP BY order_id, change_type HAVING COUNT(*) > 1
    ) d
);
SET @dedup_sql := IF(@dup_count > 0,
    'UPDATE `bbs_rider_balance_record` t1 '
        || 'JOIN `bbs_rider_balance_record` t2 '
        || 'ON t1.order_id = t2.order_id AND t1.change_type = t2.change_type AND t1.id < t2.id '
        || 'SET t1.order_id = CONCAT(t1.order_id, '':dup:'', t1.id) '
        || 'WHERE t1.order_id IS NOT NULL',
    'SELECT 1');
PREPARE dedup_stmt FROM @dedup_sql;
EXECUTE dedup_stmt;
DEALLOCATE PREPARE dedup_stmt;

-- 2) 守卫式添加唯一索引（MySQL 唯一索引允许多 NULL，其他 change_type 的 NULL order_id 不受约束）
SET @idx_exists := (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'bbs_rider_balance_record'
      AND INDEX_NAME = 'uk_rider_income_order'
);
SET @idx_sql := IF(@idx_exists = 0,
    'ALTER TABLE `bbs_rider_balance_record` ADD UNIQUE KEY `uk_rider_income_order` (`order_id`, `change_type`)',
    'SELECT 1');
PREPARE idx_stmt FROM @idx_sql;
EXECUTE idx_stmt;
DEALLOCATE PREPARE idx_stmt;
