-- U163：回滚公告受众列。
ALTER TABLE announcement
    DROP KEY idx_announcement_audience,
    DROP COLUMN audience;
