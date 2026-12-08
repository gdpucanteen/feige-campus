-- Freeze the exact secondhand weight-pricing revision together with the fee fact.
-- NULL means a legacy order whose applied revision cannot be reconstructed.
ALTER TABLE secondhand_fee_snapshot
    ADD COLUMN errand_pricing_revision INT NULL
        COMMENT '二手订单合票运费取价 revision；NULL=历史或无法追溯，0=内置缺省价目'
        AFTER errand_fee_minor,
    ADD CONSTRAINT chk_sh_fee_snapshot_errand_revision
        CHECK (errand_pricing_revision IS NULL OR errand_pricing_revision >= 0);

ALTER TABLE errand_order
    ADD COLUMN source_pricing_revision INT NULL
        COMMENT '来源二手运费取价 revision；NULL=历史或无法追溯，0=内置缺省价目'
        AFTER source_counterparty_id,
    ADD CONSTRAINT chk_errand_source_pricing_revision
        CHECK (source_pricing_revision IS NULL OR source_pricing_revision >= 0);
