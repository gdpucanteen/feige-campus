-- =====================================================================================
-- V16 平台端口适配器（feige-infrastructure db/platform）落地时暴露的并发控制缺口
--
-- 与 V11 同源的教训：端口契约要求按 version 做 CAS / 按唯一键判重，但建表时漏了载体。
-- 缺列或缺键的后果不是报错而是静默失真：CAS 无处落谓词、判重只能靠"先查后插"，
-- 并发窗口内重复送审 / 重复开单 / 后写覆盖前写全都会发生，且谁都不会看到冲突。
--
-- 逐条说明：
-- (1) payment_callback_inbox.version
--     CallbackInboxRecord 每次状态推进（recordIdentity / markDecrypt / bindOrder /
--     markApplied / markDuplicate / markManual）递增 version，端口 update(record, expectedVersion)
--     以它做 CAS。渠道回调重放与人工处置并发时没有这列就会互相覆盖。
-- (2) search_index_build_run.version
--     IndexBuildRun.advance/expect/recordMismatch/succeed/fail 都递增 version；
--     重建游标推进与结单必须 CAS，否则两个重建协程互相推进游标会丢批。
-- (3) moderation_queue_item.escalation_depth
--     ModerationItem.escalatedBy() 把 escalationDepth+1 且条目保持 OPEN，"升级链最多一层"
--     依赖该深度在重启后仍然可见；V7 漏建此列会导致升级次数被重置、可无限升级。
-- (4) moderation_queue_item.open_dedup_key + uk_moderation_open
--     端口契约"同一 (target_type, target_id, policy_code) 只允许一条 OPEN 待办"。
--     MySQL 没有部分索引，用 STORED 生成列表达"仅 OPEN 行参与唯一约束"：
--     终结（CLOSED）行的键为 NULL，唯一索引不约束 NULL，同一目标结案后可再次送审。
-- (5) content_report.uk_content_report_dedup
--     端口契约"同一举报人同一目标同一理由不允许重复开单"，insert 需依赖唯一键把
--     1062 翻译成 false（DuplicateKeys 判定），先查后插挡不住并发举报。
-- =====================================================================================

ALTER TABLE payment_callback_inbox
    ADD COLUMN version BIGINT NOT NULL DEFAULT 1 COMMENT '行版本号，回调状态推进 CAS 用' AFTER processed_at;

ALTER TABLE search_index_build_run
    ADD COLUMN version BIGINT NOT NULL DEFAULT 1 COMMENT '行版本号，游标推进/结单 CAS 用' AFTER operator_id;

ALTER TABLE moderation_queue_item
    ADD COLUMN escalation_depth INT NOT NULL DEFAULT 0 COMMENT '升级次数；升级链最多一层，重启后必须可见' AFTER state,
    ADD COLUMN open_dedup_key VARCHAR(160)
        GENERATED ALWAYS AS (IF(state = 'OPEN', CONCAT(target_type, ':', HEX(target_id), ':', policy_code), NULL)) STORED
        COMMENT 'OPEN 去重键：仅 OPEN 行非 NULL（唯一索引不约束 NULL，结案后可再次送审）',
    ADD UNIQUE KEY uk_moderation_open (open_dedup_key);

ALTER TABLE content_report
    ADD UNIQUE KEY uk_content_report_dedup (reporter_id, target_type, target_id, reason_code);
