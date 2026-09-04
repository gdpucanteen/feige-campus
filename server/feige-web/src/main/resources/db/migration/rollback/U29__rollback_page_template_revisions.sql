-- Manual rollback only. Export revision/outbox tables before executing this script.
DROP TABLE IF EXISTS `bbs_page_template_release_outbox`;
DROP TABLE IF EXISTS `bbs_page_template_revision`;
ALTER TABLE `bbs_page_template`
    DROP COLUMN IF EXISTS `published_at`,
    DROP COLUMN IF EXISTS `published_version_id`,
    DROP COLUMN IF EXISTS `draft_version_id`;
