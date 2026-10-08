-- U46__notification_dedupe_message_dimension.sql (rollback of V46)
-- 收窄回 VARCHAR(160) 是有损回滚：V46 之后落库的 DM 通知键带消息维度（~163 字符），
-- 收窄会直接超宽报错。仅当确认 V46 后没有新 DM 通知落库
-- （SELECT MAX(CHAR_LENGTH(dedupe_key)) FROM notification <= 160）后才执行；
-- 否则先把超长行导出归档。

ALTER TABLE notification
    MODIFY COLUMN dedupe_key VARCHAR(160) NOT NULL COMMENT 'recipient+actor+action+target，不同操作者不得被合并';
