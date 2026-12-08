ALTER TABLE media_object
    DROP KEY uk_media_dedupe_key,
    DROP COLUMN dedupe_key;
