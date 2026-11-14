-- U159（回滚 V159）：整表删除。
--
-- 安全边界：本表只有两个"开关值"，没有资金事实——删表不会丢失任何一笔钱、任何一张单。
-- 若已经有人在用（例如买家入口开过），回滚后行为回到"入口默认开、无自付上限"，
-- 与改造前逐字一致；审计记录留在 admin_audit，不受本回滚影响。

-- 目录登记行一并撤回：先删行、再删表，回滚后 schema 目录里不留一条指向已消失的表。
DELETE FROM schema_catalog WHERE table_name = 'errand_fee_sharing_settings';

DROP TABLE IF EXISTS `errand_fee_sharing_settings`;
