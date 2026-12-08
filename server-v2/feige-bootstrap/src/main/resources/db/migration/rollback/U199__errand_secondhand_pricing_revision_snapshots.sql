ALTER TABLE errand_order
    DROP CHECK chk_errand_source_pricing_revision,
    DROP COLUMN source_pricing_revision;

ALTER TABLE secondhand_fee_snapshot
    DROP CHECK chk_sh_fee_snapshot_errand_revision,
    DROP COLUMN errand_pricing_revision;
