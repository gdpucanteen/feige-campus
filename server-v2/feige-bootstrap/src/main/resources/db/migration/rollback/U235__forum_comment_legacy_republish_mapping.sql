ALTER TABLE content_comment
    DROP INDEX uk_content_comment_legacy_source,
    DROP COLUMN legacy_source_comment_id;
