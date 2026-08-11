-- U7: 回滚 V7__pay_record_order_type_and_indexes.sql
-- 回滚: 移除 pay_record.orderType、secondhand 索引、party_join 唯一约束

DROP INDEX IF EXISTS `uk_party_user` ON `bbs_party_join`;
DROP INDEX IF EXISTS `idx_secondhand_publisher_state` ON `bbs_second_hand_order`;
ALTER TABLE `bbs_pay_record` DROP COLUMN IF EXISTS `orderType`;
