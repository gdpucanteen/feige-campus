-- Rollback for V1__v2_baseline.sql
-- 逆序删除本迁移新建的表；数据回滚不适用（账务与审计事实只能反向分录），
-- 因此本文件只在"整库重建/演练环境销毁重跑"场景执行，生产禁止直接跑。
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `logistics_event`;
DROP TABLE IF EXISTS `errand_settlement_fact`;
DROP TABLE IF EXISTS `errand_rider_profile`;
DROP TABLE IF EXISTS `errand_order`;
DROP TABLE IF EXISTS `arbitration_case`;
DROP TABLE IF EXISTS `secondhand_settlement_fact`;
DROP TABLE IF EXISTS `secondhand_order`;
DROP TABLE IF EXISTS `secondhand_listing`;
DROP TABLE IF EXISTS `user_profile_privacy`;
DROP TABLE IF EXISTS `notification`;
DROP TABLE IF EXISTS `follow_fact`;
DROP TABLE IF EXISTS `direct_message`;
DROP TABLE IF EXISTS `conversation`;
DROP TABLE IF EXISTS `content_report`;
DROP TABLE IF EXISTS `favorite_item`;
DROP TABLE IF EXISTS `favorite_folder`;
DROP TABLE IF EXISTS `content_reaction`;
DROP TABLE IF EXISTS `content_comment`;
DROP TABLE IF EXISTS `media_object`;
DROP TABLE IF EXISTS `content_media`;
DROP TABLE IF EXISTS `content`;
DROP TABLE IF EXISTS `access_policy_change`;
DROP TABLE IF EXISTS `student_verification`;
DROP TABLE IF EXISTS `device_session`;
DROP TABLE IF EXISTS `tenant_membership`;
DROP TABLE IF EXISTS `credential`;
DROP TABLE IF EXISTS `account`;
DROP TABLE IF EXISTS `school`;
SET FOREIGN_KEY_CHECKS = 1;
