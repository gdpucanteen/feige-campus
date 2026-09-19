-- U13 回滚 V13__social_port_alignment.sql（social 端口对齐）
--
-- 注意：client_message_id 收回到 VARCHAR(64) 是有损回滚——已写入的长作用域键会被截断或报错。
-- 仅当确认表中不存在长度超过 64 的作用域键（SELECT MAX(CHAR_LENGTH(client_message_id)) <= 64）后才执行，
-- 否则先把超长行导出归档。

ALTER TABLE content_report
    DROP KEY uk_report_reporter;

ALTER TABLE notification
    DROP KEY idx_notification_event,
    DROP KEY idx_notification_scope,
    DROP COLUMN event_id,
    DROP COLUMN actor_id,
    DROP COLUMN content_id,
    DROP COLUMN exposed_actor_id;

ALTER TABLE direct_message
    DROP KEY idx_message_scope,
    DROP COLUMN quoted_content_id,
    MODIFY COLUMN client_message_id VARCHAR(64) NOT NULL COMMENT '客户端幂等键，弱网重试不产生第二条事实';
