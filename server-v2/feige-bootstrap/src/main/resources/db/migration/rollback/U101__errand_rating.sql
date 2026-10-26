-- U101__errand_rating.sql
-- 回滚 V101：撤销评价表与 catalog 登记。评价为 append-only 事实，回滚即丢弃该期间评价数据。

DELETE FROM schema_catalog WHERE table_name = 'errand_rating';

DROP TABLE IF EXISTS `errand_rating`;
