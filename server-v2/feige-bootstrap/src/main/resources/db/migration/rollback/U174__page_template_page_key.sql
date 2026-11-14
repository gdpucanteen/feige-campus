DROP INDEX idx_page_key_applied ON page_template;

ALTER TABLE page_template
    DROP COLUMN page_key;
