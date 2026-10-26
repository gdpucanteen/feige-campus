-- Rollback V109：移除协议/政策文档表及其 schema_catalog 登记。
-- 种子数据随表一并删除（V109 播种的三份 DRAFT 占位文档）。

DELETE FROM schema_catalog WHERE created_by_migration = 'V109__agreement_document.sql';
DROP TABLE IF EXISTS `agreement_document`;
