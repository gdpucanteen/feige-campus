ALTER TABLE secondhand_global_setting
    ADD COLUMN sale_reminder_enabled TINYINT GENERATED ALWAYS AS (
        COALESCE(JSON_UNQUOTE(JSON_EXTRACT(settings_json, '$.operational.saleReminder.enabled')), 'false') = 'true'
    ) STORED,
    ADD INDEX idx_sh_setting_sale_reminder (sale_reminder_enabled, tenant_id);

ALTER TABLE secondhand_listing
    ADD COLUMN sale_cycle_started_at DATETIME(6) NULL,
    ADD COLUMN sale_reminder_cycle_at DATETIME(6) NULL,
    ADD COLUMN sale_reminded_at DATETIME(6) NULL,
    ADD COLUMN sale_reminder_count TINYINT UNSIGNED NOT NULL DEFAULT 0,
    ADD COLUMN sale_freshness_anchor_at DATETIME(6) GENERATED ALWAYS AS (
        GREATEST(created_at, COALESCE(sale_cycle_started_at, created_at), COALESCE(last_confirmed_on_sale_at, created_at))
    ) STORED,
    ADD INDEX idx_sh_listing_sale_reminder (tenant_id, state, anonymous, deleted_at, sale_freshness_anchor_at, id);
