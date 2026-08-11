-- U13: 回滚 V13__security_indexes_new_tables_i18n.sql
-- 回滚: 移除 openId 唯一索引、phoneHash 字段、School appSecret 字段、新业务表、i18n 字段

-- 移除 i18n 多语言字段
ALTER TABLE `bbs_exchange_item` DROP COLUMN IF EXISTS `name_ja`;
ALTER TABLE `bbs_exchange_item` DROP COLUMN IF EXISTS `name_zh_tw`;
ALTER TABLE `bbs_exchange_item` DROP COLUMN IF EXISTS `name_en`;
ALTER TABLE `bbs_plate` DROP COLUMN IF EXISTS `plate_name_ja`;
ALTER TABLE `bbs_plate` DROP COLUMN IF EXISTS `plate_name_zh_tw`;
ALTER TABLE `bbs_plate` DROP COLUMN IF EXISTS `plate_name_en`;
ALTER TABLE `bbs_school` DROP COLUMN IF EXISTS `school_name_ja`;
ALTER TABLE `bbs_school` DROP COLUMN IF EXISTS `school_name_zh_tw`;
ALTER TABLE `bbs_school` DROP COLUMN IF EXISTS `school_name_en`;

-- 删除新业务表
DROP TABLE IF EXISTS `bbs_party_join`;
DROP TABLE IF EXISTS `bbs_party`;
DROP TABLE IF EXISTS `bbs_seven_day_couple`;
DROP TABLE IF EXISTS `bbs_blind_box`;
DROP TABLE IF EXISTS `bbs_lottery_participant`;
DROP TABLE IF EXISTS `bbs_lottery`;
DROP TABLE IF EXISTS `bbs_clock_in`;

-- 移除 School appSecret 字段
ALTER TABLE `bbs_school` DROP COLUMN IF EXISTS `appSecret`;

-- 移除 phoneHash 索引和字段
DROP INDEX IF EXISTS `idx_user_phone_hash` ON `bbs_user`;
ALTER TABLE `bbs_user` DROP COLUMN IF EXISTS `phoneHash`;

-- 移除 openId 唯一索引
DROP INDEX IF EXISTS `uk_user_openid` ON `bbs_user`;
