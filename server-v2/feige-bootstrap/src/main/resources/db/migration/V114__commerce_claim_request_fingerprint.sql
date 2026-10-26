-- V114: 幂等命令加请求指纹列（"同键不同体 409"的前置）
--
-- 契约承诺同一 Idempotency-Key 换请求体要 409，但 Claim 只存 scopedKey/结果 ID，无法判断
-- "同键是不是同一句话"。这里先落列：
--   * 新写入方占键时写规范化请求指纹（排除 traceId/时间等易变字段）；
--   * 历史行与尚未接入的调用点为 NULL，重放遇到 NULL 视为"旧记录、不比较"，不打断在途键；
--   * 比较与 409 抛错在应用层落地（同卡后续切片），本迁移只提供载体。
ALTER TABLE commerce_command_claim
    ADD COLUMN request_fingerprint VARCHAR(64) NULL
        COMMENT '请求指纹（规范化命令摘要）；NULL = 该写入方尚未接入比较'
        AFTER completed_at;
