-- 订阅和通知投递是用户选择及发送审计事实；存在业务行时拒绝回滚，避免丢失记录。
ALTER TABLE secondhand_campaign_start_delivery
    ADD CONSTRAINT chk_campaign_start_delivery_empty CHECK (tenant_id = 0) ENFORCED;
ALTER TABLE secondhand_campaign_start_outbox
    ADD CONSTRAINT chk_campaign_start_outbox_empty CHECK (tenant_id = 0) ENFORCED;
ALTER TABLE secondhand_campaign_subscription
    ADD CONSTRAINT chk_campaign_subscription_empty CHECK (tenant_id = 0) ENFORCED;

DROP TABLE IF EXISTS secondhand_campaign_start_delivery;
DROP TABLE IF EXISTS secondhand_campaign_start_outbox;
DROP TABLE IF EXISTS secondhand_campaign_subscription;
DELETE FROM schema_catalog WHERE created_by_migration = 'V270__secondhand_campaign_reminder.sql';
