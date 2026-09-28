-- V35 rollback: remove only the uniqueness guard. Deduplicated rows are not
-- recreated because restoring them would invent historical citation facts.

SET @idx_exists = (
    SELECT COUNT(DISTINCT INDEX_NAME)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'ai_rag_citation'
      AND INDEX_NAME = 'uk_ai_citation_message_content'
);
SET @sql = IF(
    @idx_exists > 0,
    'ALTER TABLE `ai_rag_citation` DROP INDEX `uk_ai_citation_message_content`',
    'SELECT ''uk_ai_citation_message_content does not exist'' AS info'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
