-- Rollback V87：恢复 V40 的 (order_id, status, from_rider) 唯一键并移除生成列（P1-11）。

-- 注意：V87 的键把终态行（open_token=NULL）排除在外，故库中可能已存在"同单 + 同发起人 +
-- 同状态"的多条终态行（V87 之后允许）；恢复旧键（覆盖三态全域）会因这些行而失败。
-- 回滚前须先清理重复终态行（保留每 (order_id, status, from_rider) 组内 created_at 最早的一条），
-- 数据转换不随本回滚自动完成。

ALTER TABLE errand_handoff
    DROP INDEX uk_handoff_open,
    ADD UNIQUE KEY uk_handoff_open (order_id, status, from_rider),
    DROP COLUMN open_token;
