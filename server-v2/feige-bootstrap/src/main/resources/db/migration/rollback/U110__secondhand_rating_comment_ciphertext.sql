-- U110: 回滚 V110
--
-- 回滚意味着应用回到"读明文"的形态；密文列里 V110 之后写入的正文会被一并丢弃
-- （代码与列同时回退，不存在只回退一半的合法状态）。
UPDATE schema_catalog
   SET pii_columns = 'comment_text'
 WHERE table_name = 'secondhand_transaction_rating';

ALTER TABLE secondhand_transaction_rating DROP COLUMN comment_ciphertext;
