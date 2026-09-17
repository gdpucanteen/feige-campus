-- V29: immutable page revisions and durable release outbox.
-- The statements are idempotent so this migration is safe on upgraded databases.
--
-- 【V38 前置于修复历史语法，已有环境需 flyway:repair 重算 checksum】
-- 原文件使用 MariaDB 专属的 `ADD COLUMN IF NOT EXISTS` 语法，MySQL 8.4 不支持，
-- 全新安装 Flyway 必失败。现原地改写为项目 V32~V37 的 information_schema 探测 +
-- PREPARE/EXECUTE 幂等风格（语义不变）。
-- bbs_page_template 的 DDL 在 docker/mysql/init/03_page_builder_migration.sql
-- （docker 首装路径），此处表存在才补列；后续 INSERT/UPDATE 回填依赖该表
-- （与 V27 同一部署路径假设）。

-- ===== bbs_page_template 补列（表存在才执行） =====
SET @tbl_exists = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_page_template');
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_page_template' AND COLUMN_NAME = 'draft_version_id');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_page_template table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE `bbs_page_template` ADD COLUMN `draft_version_id` BIGINT NULL COMMENT ''current draft revision'' AFTER `status`',
        'SELECT ''bbs_page_template.draft_version_id already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_page_template' AND COLUMN_NAME = 'published_version_id');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_page_template table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE `bbs_page_template` ADD COLUMN `published_version_id` BIGINT NULL COMMENT ''current published revision'' AFTER `draft_version_id`',
        'SELECT ''bbs_page_template.published_version_id already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bbs_page_template' AND COLUMN_NAME = 'published_at');
SET @sql = IF(@tbl_exists = 0,
    'SELECT ''bbs_page_template table not found, skipped'' AS info',
    IF(@col_exists = 0,
        'ALTER TABLE `bbs_page_template` ADD COLUMN `published_at` DATETIME NULL COMMENT ''last publish time'' AFTER `published_version_id`',
        'SELECT ''bbs_page_template.published_at already exists'' AS info'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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
