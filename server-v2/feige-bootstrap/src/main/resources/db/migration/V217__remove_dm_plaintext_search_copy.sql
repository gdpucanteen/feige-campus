-- 会话正文搜索改为服务端解密密文后按页匹配，不再保留可检索的明文正文副本。
-- 发布前先部署不读写 body_search 的应用版本；该迁移会删除线上列及其全部当前值。
-- 历史备份仍可能包含旧列，必须按备份保留策略到期销毁并留存外部验收证据。
ALTER TABLE direct_message
    DROP COLUMN body_search;

UPDATE schema_catalog
SET pii_columns = 'body_ciphertext'
WHERE table_name = 'direct_message';
