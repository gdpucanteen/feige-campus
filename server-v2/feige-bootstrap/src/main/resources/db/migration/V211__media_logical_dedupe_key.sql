ALTER TABLE media_object
    ADD COLUMN dedupe_key VARCHAR(512) NULL;

UPDATE media_object SET dedupe_key = object_key;

ALTER TABLE media_object
    MODIFY COLUMN dedupe_key VARCHAR(512) NOT NULL,
    ADD UNIQUE KEY uk_media_dedupe_key (dedupe_key);
