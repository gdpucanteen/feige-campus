ALTER TABLE school_user_sanction
    DROP KEY idx_school_user_sanction_expiry_notice,
    DROP COLUMN expiry_notice_at;
