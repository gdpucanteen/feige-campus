-- 仅恢复兼容列以便数据库结构回退；不会恢复被 V217 删除的历史搜索副本。
-- V2-only 发布流程禁止回滚到仍依赖 body_search 的旧应用版本。
ALTER TABLE direct_message
    ADD COLUMN body_search VARCHAR(2000) NULL COMMENT '已停用的历史正文搜索副本；不得由 V2 应用读取或写入' AFTER body_ciphertext;

UPDATE schema_catalog
SET pii_columns = 'body_ciphertext,body_search'
WHERE table_name = 'direct_message';
