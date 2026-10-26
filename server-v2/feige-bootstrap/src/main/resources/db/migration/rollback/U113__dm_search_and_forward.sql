-- U113: 回滚 V113 私信会话内搜索 + 消息转发
--
-- 回滚意味着搜索与转发能力整体下线：两列连同数据一并丢弃。代码与表同时回退，
-- 不存在"只回退一半"的合法状态；schema_catalog 的 pii_columns 同步还原。

ALTER TABLE direct_message
    DROP COLUMN forwarded_from_message_id,
    DROP COLUMN body_search;

UPDATE schema_catalog
SET pii_columns = 'body_ciphertext'
WHERE table_name = 'direct_message';
