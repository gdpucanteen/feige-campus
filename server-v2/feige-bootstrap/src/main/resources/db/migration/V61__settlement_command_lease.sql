-- V61: 结算命令队列领取租约（fullaudit-20261006 D-FA-033）——claimPending 此前是
-- "人人可读同批行"的裸 SELECT：多副本 worker 重复执行全靠资金侧 businessEventId
-- 幂等兜底，回执重放与告警噪音随副本数线性放大；持续失败的命令每 2s 无限重试、
-- 无预算无退避。本批补齐 durable_job/Outbox 同款的三件套：
--   lease_owner / lease_until —— 领取互斥（到期未终态的行可被任意副本重新领取，进程崩溃自愈）；
--   attempts                  —— 重试预算，达上限由 releaseClaim 转 REJECTED
--                                （submit 对 REJECTED 行的条件复位是既有的人工重投通道）。
--
-- 纯 ALTER：无新表、无新 *_ciphertext 列，schema_catalog 不需要新登记（V53 口径）。
ALTER TABLE commerce_settlement_command
    ADD COLUMN lease_owner VARCHAR(64) NULL COMMENT '领取副本署名；NULL=未被持有' AFTER updated_at,
    ADD COLUMN lease_until DATETIME(6) NULL COMMENT '租约到期时刻；到期未终态可被重新领取' AFTER lease_owner,
    ADD COLUMN attempts    INT         NOT NULL DEFAULT 0 COMMENT '领取次数；达预算转 REJECTED 走人工通道' AFTER lease_until;

CREATE INDEX idx_settlement_cmd_due ON commerce_settlement_command (state, lease_until);
