-- Rollback for V17__platform_adapter_fact_columns.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行：删列后对应端口的契约失去载体——
-- AI 回补 CAS、课表批次重放判定、通知渠道回执、退订/免打扰偏好都会退回静默失真。
-- 顺序：先删依赖行（偏好表整表），再删列；索引随所在列一起删除。

DROP TABLE IF EXISTS `notification_preference`;

ALTER TABLE notification DROP COLUMN delivered_channels;

ALTER TABLE course_rating DROP COLUMN snapshot_visibility;
ALTER TABLE course_rating DROP COLUMN snapshot_pseudonym_id;
ALTER TABLE course_rating DROP COLUMN snapshot_anonymous;
ALTER TABLE course_rating DROP COLUMN snapshot_author_verification_school_id;
ALTER TABLE course_rating DROP COLUMN snapshot_author_verification;
ALTER TABLE course_rating DROP COLUMN snapshot_policy_version;

ALTER TABLE course_session DROP KEY idx_session_term_batch;
ALTER TABLE course_session DROP COLUMN superseded_at;
ALTER TABLE course_session DROP COLUMN imported_at;
ALTER TABLE course_session DROP COLUMN batch_key;

ALTER TABLE ai_usage_record DROP COLUMN version;

DELETE FROM schema_catalog WHERE table_name = 'notification_preference'
   AND created_by_migration = 'V17__platform_adapter_fact_columns.sql';
