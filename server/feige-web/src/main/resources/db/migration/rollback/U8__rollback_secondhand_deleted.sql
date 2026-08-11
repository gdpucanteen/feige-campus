-- U8: 回滚 V8__fix_secondhand_table_deleted_column.sql
-- 回滚: 移除 bbs_second_hand_order.deleted 列和索引

DROP INDEX IF EXISTS `idx_secondhand_order_deleted` ON `bbs_second_hand_order`;
ALTER TABLE `bbs_second_hand_order` DROP COLUMN IF EXISTS `deleted`;
