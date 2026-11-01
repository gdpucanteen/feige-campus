-- U130 回滚：移除私信引用列（V130）。
ALTER TABLE direct_message
    DROP COLUMN reply_to_message_id;
