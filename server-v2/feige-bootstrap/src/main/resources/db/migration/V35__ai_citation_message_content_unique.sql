-- V35: one citation per assistant message and source content.
-- Older releases only had a surrogate primary key, so concurrent completion
-- retries could create duplicate (message_id, content_id) rows.

CREATE TEMPORARY TABLE tmp_ai_citation_canonical (
    message_id BINARY(16) NOT NULL,
    content_id BINARY(16) NOT NULL,
    citation_id BINARY(16) NOT NULL,
    PRIMARY KEY (message_id, content_id)
) ENGINE = InnoDB;

INSERT INTO tmp_ai_citation_canonical (message_id, content_id, citation_id)
SELECT ranked.message_id, ranked.content_id, ranked.citation_id
FROM (
    SELECT c.message_id,
           c.content_id,
           c.id AS citation_id,
           ROW_NUMBER() OVER (
               PARTITION BY c.message_id, c.content_id
               ORDER BY c.created_at ASC, c.id ASC
           ) AS rn
    FROM ai_rag_citation c
) ranked
WHERE ranked.rn = 1;

DELETE c
FROM ai_rag_citation c
WHERE EXISTS (
    SELECT 1
    FROM tmp_ai_citation_canonical canonical
    WHERE canonical.message_id = c.message_id
      AND canonical.content_id = c.content_id
      AND canonical.citation_id <> c.id
);

SET @idx_exists = (
    SELECT COUNT(DISTINCT INDEX_NAME)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'ai_rag_citation'
      AND INDEX_NAME = 'uk_ai_citation_message_content'
);
SET @sql = IF(
    @idx_exists = 0,
    'ALTER TABLE `ai_rag_citation` ADD UNIQUE INDEX `uk_ai_citation_message_content` (`message_id`, `content_id`)',
    'SELECT ''uk_ai_citation_message_content already exists'' AS info'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

DROP TEMPORARY TABLE IF EXISTS tmp_ai_citation_canonical;
