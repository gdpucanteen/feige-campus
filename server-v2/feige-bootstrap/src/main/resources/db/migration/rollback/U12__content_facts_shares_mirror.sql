-- Rollback for V12__content_facts_shares_mirror.sql
-- 只在"整库重建/演练环境销毁重跑"场景执行。
-- 生产不得回滚本文件：content_fact / share_grant 一删，阅读/点赞/收藏/转发计数与全部
-- 分享链接同时失忆，且 share_grant 的 token→content 映射无法从任何其他表重建。
SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS `content_notification_mirror`;
DROP TABLE IF EXISTS `content_fact`;
DROP TABLE IF EXISTS `share_grant`;

ALTER TABLE content
    DROP COLUMN repost_note_ciphertext,
    DROP COLUMN lost_found_ciphertext,
    DROP COLUMN lost_found_orientation,
    DROP COLUMN review_reviewer_id,
    DROP COLUMN review_outcome,
    DROP COLUMN review_reviewed_at,
    DROP COLUMN review_reason,
    DROP COLUMN review_evidence_type,
    DROP COLUMN review_policy_version,
    DROP COLUMN revision,
    DROP COLUMN collapsed,
    DROP COLUMN deleted_by;

ALTER TABLE content_media
    DROP COLUMN media_kind,
    DROP COLUMN size_bytes,
    DROP COLUMN duration_seconds;

UPDATE schema_catalog SET pii_columns = 'body_ciphertext' WHERE table_name = 'content';

SET FOREIGN_KEY_CHECKS = 1;
