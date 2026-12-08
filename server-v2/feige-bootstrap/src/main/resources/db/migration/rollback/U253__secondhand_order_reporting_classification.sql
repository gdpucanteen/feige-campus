ALTER TABLE secondhand_order
    ADD CONSTRAINT chk_sh_order_reporting_undo CHECK (reporting_version = 0) ENFORCED;
ALTER TABLE secondhand_order
    DROP CHECK chk_sh_order_reporting_undo,
    DROP CHECK chk_sh_order_reporting_version,
    DROP COLUMN reporting_version,
    DROP COLUMN reporting_test_order;
