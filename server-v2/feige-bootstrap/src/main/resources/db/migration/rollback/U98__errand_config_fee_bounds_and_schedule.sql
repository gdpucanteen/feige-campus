-- U98__errand_config_fee_bounds_and_schedule.sql
-- 回滚 V98：撤销费用区间与定时生效三列。
-- 注意：回滚前若存在 SCHEDULED 行，其状态词表将不再合法——本回滚按"先清 SCHEDULED 行
-- （转为 SUPERSEDED，保留审计），再撤列"的顺序执行。

UPDATE errand_fulfillment_config SET status = 'SUPERSEDED' WHERE status = 'SCHEDULED';

ALTER TABLE errand_fulfillment_config
    DROP COLUMN min_fee_minor,
    DROP COLUMN max_fee_minor,
    DROP COLUMN effective_at;

ALTER TABLE errand_fulfillment_config
    MODIFY COLUMN status VARCHAR(16) NOT NULL COMMENT 'DRAFT/PUBLISHED/SUPERSEDED';
