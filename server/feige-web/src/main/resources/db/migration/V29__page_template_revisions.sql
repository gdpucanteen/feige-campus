-- V29: immutable page revisions and durable release outbox.
-- The statements are idempotent so this migration is safe on upgraded databases.

ALTER TABLE `bbs_page_template`
    ADD COLUMN IF NOT EXISTS `draft_version_id` BIGINT NULL COMMENT 'current draft revision' AFTER `status`,
    ADD COLUMN IF NOT EXISTS `published_version_id` BIGINT NULL COMMENT 'current published revision' AFTER `draft_version_id`,
    ADD COLUMN IF NOT EXISTS `published_at` DATETIME NULL COMMENT 'last publish time' AFTER `published_version_id`;

CREATE TABLE IF NOT EXISTS `bbs_page_template_revision` (
    `id` BIGINT NOT NULL COMMENT 'revision id',
    `template_id` BIGINT NOT NULL COMMENT 'page template id',
    `revision_no` INT NOT NULL COMMENT 'monotonic revision number per template',
    `schema` LONGTEXT NOT NULL COMMENT 'immutable page schema snapshot',
    `schema_hash` CHAR(64) NOT NULL COMMENT 'SHA-256 of canonical schema',
    `source` VARCHAR(20) NOT NULL DEFAULT 'SAVE' COMMENT 'SAVE/ROLLBACK/MIGRATION',
    `validation_state` VARCHAR(20) NOT NULL DEFAULT 'UNVERIFIED' COMMENT 'VALID/UNVERIFIED/INVALID',
    `created_by` VARCHAR(64) NULL,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `deleted` TINYINT NOT NULL DEFAULT 0,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_page_revision_no` (`template_id`, `revision_no`),
    KEY `idx_page_revision_template_created` (`template_id`, `created_at` DESC),
    KEY `idx_page_revision_validation` (`validation_state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='immutable page schema revisions';

CREATE TABLE IF NOT EXISTS `bbs_page_template_release_outbox` (
    `id` BIGINT NOT NULL COMMENT 'outbox id',
    `release_id` VARCHAR(64) NOT NULL COMMENT 'idempotent release id',
    `template_id` BIGINT NOT NULL,
    `revision_id` BIGINT NOT NULL,
    `school_id` INT NULL,
    `state` VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/PROCESSING/SUCCEEDED/FAILED',
    `attempts` INT NOT NULL DEFAULT 0,
    `next_attempt_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `last_error` VARCHAR(1000) NULL,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `processed_at` DATETIME NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_page_release_id` (`release_id`),
    KEY `idx_page_outbox_pending` (`state`, `next_attempt_at`),
    KEY `idx_page_outbox_template` (`template_id`, `revision_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='page release cache outbox';

-- Backfill one immutable snapshot for every existing page. Legacy arrays remain
-- readable and are normalized by the shared schema boundary during cutover.
INSERT INTO `bbs_page_template_revision`
    (`id`, `template_id`, `revision_no`, `schema`, `schema_hash`, `source`, `validation_state`, `created_by`, `created_at`)
SELECT
    (CAST(p.`id` AS UNSIGNED) * 1000 + 1),
    p.`id`,
    1,
    COALESCE(p.`schema`, '{"schemaVersion":1,"blocks":[]}'),
    SHA2(COALESCE(p.`schema`, '{"schemaVersion":1,"blocks":[]}'), 256),
    'MIGRATION',
    'UNVERIFIED',
    p.`create_by`,
    COALESCE(p.`create_time`, CURRENT_TIMESTAMP)
FROM `bbs_page_template` p
WHERE NOT EXISTS (
    SELECT 1 FROM `bbs_page_template_revision` r
    WHERE r.`template_id` = p.`id` AND r.`revision_no` = 1
);

UPDATE `bbs_page_template` p
JOIN `bbs_page_template_revision` r
  ON r.`template_id` = p.`id` AND r.`revision_no` = 1
SET p.`draft_version_id` = COALESCE(p.`draft_version_id`, r.`id`),
    p.`published_version_id` = CASE WHEN p.`status` = 1 THEN COALESCE(p.`published_version_id`, r.`id`) ELSE p.`published_version_id` END;
