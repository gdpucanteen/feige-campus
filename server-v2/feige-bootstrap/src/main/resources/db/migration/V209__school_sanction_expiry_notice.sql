ALTER TABLE school_user_sanction
    ADD COLUMN expiry_notice_at DATETIME(6) NULL,
    ADD KEY idx_school_user_sanction_expiry_notice (revoked_at, expiry_notice_at, ends_at, id);
