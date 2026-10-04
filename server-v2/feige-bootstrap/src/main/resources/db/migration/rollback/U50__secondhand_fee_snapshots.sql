-- Rollback V50：移除费用快照表及其数据分类登记。
DELETE FROM schema_catalog WHERE created_by_migration = 'V50__secondhand_fee_snapshots.sql';
DROP TABLE IF EXISTS `secondhand_fee_snapshot`;
