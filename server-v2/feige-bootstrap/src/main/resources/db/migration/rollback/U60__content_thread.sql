-- Rollback V60：移除串根列与索引。追加帖还原为独立普通帖（正文/回复不丢失，仅断开串关系）。
ALTER TABLE content DROP KEY idx_content_thread_root;
ALTER TABLE content DROP COLUMN thread_root_id;
