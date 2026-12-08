DROP INDEX uk_page_key_applied ON page_template;

ALTER TABLE page_template
    DROP COLUMN applied_binding;
