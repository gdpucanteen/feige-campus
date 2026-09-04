-- Add tenant scope to page templates. Existing records remain global (school_id = 0).
SET @has_school_id := (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'bbs_page_template' AND column_name = 'school_id'
);
SET @ddl := IF(@has_school_id = 0,
    'ALTER TABLE bbs_page_template ADD COLUMN school_id INT NOT NULL DEFAULT 0 COMMENT ''0=global template'' AFTER page_type',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_index := (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'bbs_page_template' AND index_name = 'idx_page_template_school_key_status'
);
SET @ddl_index := IF(@has_index = 0,
    'CREATE INDEX idx_page_template_school_key_status ON bbs_page_template (school_id, page_key, status)',
    'SELECT 1');
PREPARE stmt_index FROM @ddl_index;
EXECUTE stmt_index;
DEALLOCATE PREPARE stmt_index;

SET @has_old_unique := (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'bbs_page_template' AND index_name = 'uk_page_key'
);
SET @ddl_drop := IF(@has_old_unique > 0,
    'ALTER TABLE bbs_page_template DROP INDEX uk_page_key',
    'SELECT 1');
PREPARE stmt_drop FROM @ddl_drop;
EXECUTE stmt_drop;
DEALLOCATE PREPARE stmt_drop;

SET @has_scope_unique := (
    SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'bbs_page_template' AND index_name = 'uk_page_school_key'
);
SET @ddl_unique := IF(@has_scope_unique = 0,
    'ALTER TABLE bbs_page_template ADD UNIQUE KEY uk_page_school_key (school_id, page_key)',
    'SELECT 1');
PREPARE stmt_unique FROM @ddl_unique;
EXECUTE stmt_unique;
DEALLOCATE PREPARE stmt_unique;
