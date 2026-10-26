-- U100__errand_config_quote_coefficients.sql
-- 回滚 V100：撤销建议价系数两列。

ALTER TABLE errand_fulfillment_config
    DROP COLUMN quote_base_fee_minor,
    DROP COLUMN quote_per_km_fee_minor;
