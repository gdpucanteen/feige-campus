-- =====================================================================================
-- V92 账号禁言列（muted_until / mute_reason）
--
-- 设计口径（与既有封禁 DISABLED 的分工，刻意不新建 banned 列）：
--   * 拉黑/封禁 = 既有 account.status='DISABLED'（V1 基线就有）：登录与令牌校验一律拒绝，
--     管理端 banAccount/unbanAccount 已带 MFA、审计、会话吊销与自我保护。本迁移不复制
--     一份 banned TINYINT，否则封禁状态出现两个真源、必然漂移。
--   * 禁言 = 本迁移新增的两列：只影响"发内容"（发帖/评论/点赞/私信），不影响登录与浏览。
--     muted_until 为 NULL = 未禁言；非空且晚于 now = 禁言生效中；早于 now = 已到期（读路径
--     按"晚于 now"判定，不回填历史）。durationMinutes=0（永久）由应用层写成远期时刻，
--     表层仍只有一个可空时间列，不引入永久布尔量。
--
-- mute_reason 与 status_reason 同列宽（V9 已落 512），但按任务口径收 500；理由是管理审计
-- 文本，不是 PII，不进 schema_catalog.pii_columns。
-- =====================================================================================

ALTER TABLE account
    ADD COLUMN muted_until DATETIME(6) NULL COMMENT '禁言到期时刻（UTC）；NULL=未禁言，晚于 now=生效中，早于 now=已到期' AFTER retention_until,
    ADD COLUMN mute_reason VARCHAR(500) NULL COMMENT '禁言原因；仅管理审计可读，不进 PII 目录' AFTER muted_until,
    ADD KEY idx_account_muted_until (muted_until);
