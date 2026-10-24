-- V110: 二手交易评价正文改为密文列（PII 收口）
--
-- 现状：V49 把 comment_text 登记为 pii_columns，但写入一直是明文——登记与事实不符。
-- 这里不做原地加密（VARCHAR(500) 装不下 Base64 密文），而是新增密文列：
--   * 新写入只落 comment_ciphertext（AES-GCM，AAD 绑本行评价 ID），comment_text 不再写；
--   * 历史行保持 comment_text 明文，读取侧在密文为空时回退读它；
--   * 存量明文的重加密属于一次性的数据作业（需要应用侧逐行加密），不在本迁移里做，
--     因此本迁移落地后"新数据已加密、旧数据仍明文"是已知的中间态。
ALTER TABLE secondhand_transaction_rating
    ADD COLUMN comment_ciphertext LONGBLOB NULL
        COMMENT '评价正文密文（PII）：AES-GCM，AAD 绑评价 ID；新写入走此列，comment_text 仅存历史明文'
        AFTER comment_text;

UPDATE schema_catalog
   SET pii_columns = 'comment_text,comment_ciphertext'
 WHERE table_name = 'secondhand_transaction_rating';
