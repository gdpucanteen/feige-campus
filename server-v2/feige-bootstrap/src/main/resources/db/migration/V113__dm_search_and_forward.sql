-- =====================================================================================
-- V113 私信：会话内搜索 + 消息转发
--
-- 设计口径：
--   * body_search：正文是 AES-GCM 加密落库（body_ciphertext LONGBLOB），SQL LIKE 无法命中密文。
--     会话内搜索按"小写归一化后的纯文本副本"做 LIKE：写入时与 body_ciphertext 同事务落库，
--     读取时按 conversation_id 收敛后再 %kw% 过滤（单会话体量有界，不建全文索引）。
--     隐私口径：body_search 是明文副本，与 body_ciphertext 同列在 schema_catalog 的 pii_columns
--     登记；它把"原始密文 dump 不可读"的保护降级为"DB 文件可读但只做关键词匹配"，
--     这是会话内服务端搜索的必要权衡（客户端搜索无法跨设备定位历史消息）。
--   * forwarded_from_message_id：转发 = 在目标会话创建一条新文本消息，正文与原消息一致；
--     该列只记录"从哪条消息转发来"，用于前端展示"已转发"标记与审计回链，不复制引用内容。
--     转发不引入 quotedContentId（那是内容卡 CONTENT/LISTING/ORDER 的专用通道），也不做
--     跨会话内容访问判定——转发的是用户自己已经能在本会话读到的文本，不是外部内容。
--
-- 不做的事：
--   * 不给 body_search 建 FULLTEXT 索引：单会话搜索先按 conversation_id 收敛到有限行集，
--     LIKE '%kw%' 的 filesort 在百行级无意义；全局跨会话搜索不在本轮范围。
--   * 不回填历史消息的 body_search：历史密文无法在迁移期解密（密钥在装配层），新消息
--     写入即填充；老消息搜不到是已知缺口，客户端搜索面板如实提示"仅搜索近期消息"。
-- =====================================================================================

ALTER TABLE direct_message
    ADD COLUMN body_search               VARCHAR(2000) NULL COMMENT '正文小写归一化副本（会话内 LIKE 搜索用；与 body_ciphertext 同事务落库，pii_columns 登记）' AFTER body_ciphertext,
    ADD COLUMN forwarded_from_message_id BINARY(16)    NULL COMMENT '转发来源消息 ID（转发=新文本消息，仅作展示/审计回链，不复制引用内容）' AFTER quoted_content_id;

-- 会话内搜索：按 conversation_id 收敛后在 body_search 上做 LIKE；(conversation_id, id) 既有索引
-- 已覆盖收敛谓词，body_search 上的 LIKE 是该子集内的行过滤，不再单列索引。

-- schema_catalog：把 body_search 加入 pii_columns（明文副本与密文同保护级别）
UPDATE schema_catalog
SET pii_columns = 'body_ciphertext,body_search'
WHERE table_name = 'direct_message';
