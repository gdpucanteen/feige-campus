ALTER TABLE media_object
    DROP KEY idx_media_delete_lease,
    DROP COLUMN delete_lease_until,
    DROP COLUMN delete_lease_token;
