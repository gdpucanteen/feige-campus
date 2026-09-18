-- Rollback for V7__community_operation_course_ai.sql
-- 逆序删除本迁移新建的表；数据回滚不适用（账务与审计事实只能反向分录），
-- 因此本文件只在"整库重建/演练环境销毁重跑"场景执行，生产禁止直接跑。
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `ai_usage_record`;
DROP TABLE IF EXISTS `ai_rag_citation`;
DROP TABLE IF EXISTS `ai_message`;
DROP TABLE IF EXISTS `ai_conversation`;
DROP TABLE IF EXISTS `moderation_queue_item`;
DROP TABLE IF EXISTS `question_bank_item`;
DROP TABLE IF EXISTS `course_rating`;
DROP TABLE IF EXISTS `teacher`;
DROP TABLE IF EXISTS `course_material`;
DROP TABLE IF EXISTS `course_session`;
DROP TABLE IF EXISTS `course`;
DROP TABLE IF EXISTS `score_entry`;
DROP TABLE IF EXISTS `clock_in_record`;
DROP TABLE IF EXISTS `party_member`;
DROP TABLE IF EXISTS `party_group`;
DROP TABLE IF EXISTS `lottery_draw`;
DROP TABLE IF EXISTS `activity_signup`;
DROP TABLE IF EXISTS `activity`;
DROP TABLE IF EXISTS `page_release`;
DROP TABLE IF EXISTS `page_revision`;
DROP TABLE IF EXISTS `page_template`;
DROP TABLE IF EXISTS `feedback_ticket`;
DROP TABLE IF EXISTS `ad_slot`;
DROP TABLE IF EXISTS `announcement`;
DROP TABLE IF EXISTS `content_topic`;
DROP TABLE IF EXISTS `topic`;
DROP TABLE IF EXISTS `board_moderator`;
DROP TABLE IF EXISTS `board`;
SET FOREIGN_KEY_CHECKS = 1;
