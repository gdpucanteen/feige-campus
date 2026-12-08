ALTER TABLE secondhand_order
    ADD COLUMN reporting_test_order BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN reporting_version BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_sh_order_reporting_version CHECK (
        reporting_version >= 0 AND (reporting_version > 0 OR reporting_test_order = FALSE));
