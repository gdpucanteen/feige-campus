-- U138：回滚 V138 persona 列（persona 可由算法重派生，删列数据无损）。
ALTER TABLE content DROP COLUMN anon_avatar_key;
ALTER TABLE content DROP COLUMN anon_alias;
ALTER TABLE content_comment DROP COLUMN anon_avatar_key;
ALTER TABLE content_comment DROP COLUMN anon_alias;
