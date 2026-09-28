-- V34: make one completed assistant message canonical for each AI usage record.
--
-- Older deployments could persist more than one assistant row for the same
-- usage_record_id because the application-level read-before-insert sequence was
-- not an arbitration point. Pick the earliest row deterministically, repair the
-- usage link, remove only duplicate assistant rows, then add the database guard.

CREATE TEMPORARY TABLE tmp_ai_usage_canonical (
    usage_record_id BINARY(16) NOT NULL,
    message_id BINARY(16) NOT NULL,
    PRIMARY KEY (usage_record_id)
) ENGINE = InnoDB;

INSERT INTO tmp_ai_usage_canonical (usage_record_id, message_id)
SELECT ranked.usage_record_id, ranked.message_id
FROM (
    SELECT m.usage_record_id,
           m.id AS message_id,
           ROW_NUMBER() OVER (
               PARTITION BY m.usage_record_id
               ORDER BY m.created_at ASC, m.id ASC
           ) AS rn
    FROM ai_message m
    WHERE m.usage_record_id IS NOT NULL
      AND m.role = 'assistant'
) ranked
WHERE ranked.rn = 1;

-- Reconcile any existing link, including a link to a non-canonical duplicate.
UPDATE ai_usage_record u
JOIN tmp_ai_usage_canonical c ON c.usage_record_id = u.id
SET u.message_id = c.message_id
WHERE NOT (u.message_id <=> c.message_id);

-- Keep orphan messages and non-assistant messages. Delete only assistant rows
-- that have a known canonical row for the same usage and are not that row.
-- MySQL 临时表在同一条语句里只能引用一次（第二次引用即 ERROR 1137 "Can't reopen table"，
-- 2026-09-28 本机首启实测），所以两个 EXISTS 不能并存，改写为对临时表的一次 JOIN：
-- JOIN 已隐含 usage_record_id 归属规范行，`c.message_id <> m.id` 排除规范行自身。
DELETE m
FROM ai_message m
JOIN tmp_ai_usage_canonical c ON c.usage_record_id = m.usage_record_id
WHERE m.role = 'assistant'
  AND c.message_id <> m.id;

-- MySQL does not support ADD UNIQUE INDEX IF NOT EXISTS. Guard the DDL through
-- information_schema so the migration remains safe to replay during recovery.
SET @idx_exists = (
    SELECT COUNT(DISTINCT INDEX_NAME)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'ai_message'
      AND INDEX_NAME = 'uk_ai_message_usage_record'
);
SET @sql = IF(
    @idx_exists = 0,
    'ALTER TABLE `ai_message` ADD UNIQUE INDEX `uk_ai_message_usage_record` (`usage_record_id`)',
    'SELECT ''uk_ai_message_usage_record already exists'' AS info'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

DROP TEMPORARY TABLE IF EXISTS tmp_ai_usage_canonical;
