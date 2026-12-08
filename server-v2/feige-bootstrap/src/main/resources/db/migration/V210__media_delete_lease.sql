ALTER TABLE media_object
    ADD COLUMN delete_lease_token BINARY(16) NULL,
    ADD COLUMN delete_lease_until DATETIME(6) NULL,
    ADD KEY idx_media_delete_lease (delete_lease_until);
