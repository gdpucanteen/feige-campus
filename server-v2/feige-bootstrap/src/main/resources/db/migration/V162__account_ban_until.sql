-- =====================================================================================
-- V162 账号限时封禁列（banned_until）
--
-- 设计口径（与 V92 禁言列同型，封禁状态仍只有一个真源）：
--   * 封禁仍由 account.status='DISABLED' 表达：登录与令牌校验一律拒绝，管理端
--     banAccount/unbanAccount 继续带 MFA、审计、会话吊销与自我保护。本迁移不引入
--     banned TINYINT，避免"封没封"出现两个答案。
--   * banned_until 只挂在 DISABLED 上：NULL = 永久封禁；非空 = 限时封禁到期时刻。
--     到期后读路径按 Account.effectiveStatus(now) 立即当 ACTIVE 放行，批量任务
--     AccountBanExpiryWorker 再把状态落成 ACTIVE 并写系统审计。
--   * 解封（enable）与自动到期（expireBan）都会把 banned_until 清回 NULL，
--     所以 ACTIVE 行永远不会带一个无法解释的到期时刻。
-- =====================================================================================

ALTER TABLE account
    ADD COLUMN banned_until DATETIME(6) NULL
        COMMENT '限时封禁到期时刻（UTC）；NULL=永久封禁或未封禁，status=DISABLED 时才非空'
        AFTER status_reason,
    ADD KEY idx_account_banned_until (banned_until);
