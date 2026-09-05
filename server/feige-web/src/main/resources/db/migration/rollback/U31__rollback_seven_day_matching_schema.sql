DROP TABLE IF EXISTS `bbs_seven_day_square`;
DROP TABLE IF EXISTS `bbs_seven_day_person`;

ALTER TABLE `bbs_seven_day_couple`
    DROP INDEX `uk_seven_day_couple_pair`,
    DROP INDEX `idx_seven_day_couple_user`,
    DROP INDEX `idx_seven_day_couple_girl`,
    ADD UNIQUE KEY `uk_seven_day_user` (`user_id`),
    DROP COLUMN IF EXISTS `batch_num`,
    DROP COLUMN IF EXISTS `boy_user_id`,
    DROP COLUMN IF EXISTS `boy_nickname`,
    DROP COLUMN IF EXISTS `girl_user_id`,
    DROP COLUMN IF EXISTS `girl_nickname`,
    DROP COLUMN IF EXISTS `couple_name`,
    DROP COLUMN IF EXISTS `square_pair`;
