-- V65: 陌生消息请求双轨（Threads requests 同型）+ 新消息选人索引。
--
-- 1) conversation 增三列：
--    pending_request  发起方未被对方关注时建立的会话为请求态；接收方回复或显式接受后转 false。
--                     请求态下发起方最多发 3 条（ErrorCode.DM_REQUEST_LIMIT，服务端硬闸）。
--    request_hidden   接收方把请求从列表隐藏（Threads 已隐藏）；只影响接收方的 scope 视图。
--    opener_id        请求发起方；存量会话为 NULL，按非请求语义的普通会话处理。
-- 2) account.display_name 前缀索引：新消息选人（GET /users?query=）按 (display_name, id) 键集分页。
ALTER TABLE conversation
    ADD COLUMN pending_request TINYINT(1) NOT NULL DEFAULT 0 COMMENT '陌生消息请求态',
    ADD COLUMN request_hidden TINYINT(1) NOT NULL DEFAULT 0 COMMENT '接收方隐藏请求（仅影响接收方视图）',
    ADD COLUMN opener_id BINARY(16) NULL COMMENT '请求发起方；NULL = 存量普通会话';
ALTER TABLE account
    ADD KEY idx_account_display_name (display_name);
