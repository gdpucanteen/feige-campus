-- Shrinking is safe only while every stored reference fits the original column.
-- In strict MySQL mode ALTER fails on longer rows instead of truncating their source identity.
ALTER TABLE user_points_log
    MODIFY COLUMN ref_type VARCHAR(32) NULL
        COMMENT '来源类型（CONTENT_POST/COMMENT/LIKE/ERRAND_COMPLETE/SECONDHAND_DEAL/SIGN_IN）';
