-- 申诉提交与裁决属于不可丢弃的审核事实。存在业务行时拒绝回滚，避免抹除审核依据。
ALTER TABLE secondhand_listing_appeal_media
    ADD CONSTRAINT chk_listing_appeal_media_empty CHECK (tenant_id = 0) ENFORCED;
ALTER TABLE secondhand_listing_appeal_decision
    ADD CONSTRAINT chk_listing_appeal_decision_empty CHECK (tenant_id = 0) ENFORCED;
ALTER TABLE secondhand_listing_appeal
    ADD CONSTRAINT chk_listing_appeal_empty CHECK (tenant_id = 0) ENFORCED;

DROP TABLE IF EXISTS secondhand_listing_appeal_media;
DROP TABLE IF EXISTS secondhand_listing_appeal_decision;
DROP TABLE IF EXISTS secondhand_listing_appeal;
DELETE FROM schema_catalog WHERE created_by_migration = 'V269__secondhand_listing_appeal.sql';
