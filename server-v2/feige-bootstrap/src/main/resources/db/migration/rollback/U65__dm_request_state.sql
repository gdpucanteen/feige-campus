-- Rollback V65：移除陌生消息请求三列与选人前缀索引。
-- 写侧自 V65 起依赖 pending_request/opener_id（发送 3 条硬闸与列表 scope 过滤），
-- 回滚后写路径会撞 Unknown column，须先回退对应版本的应用。
ALTER TABLE conversation
    DROP COLUMN pending_request,
    DROP COLUMN request_hidden,
    DROP COLUMN opener_id;
ALTER TABLE account
    DROP KEY idx_account_display_name;
