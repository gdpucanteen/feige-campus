-- =====================================================================================
-- V134 每日任务领取事实（growth_task_claim）
--
-- 口径：
--   * 任务定义是代码里的固定策略（GrowthTask 枚举）：发帖/评论/点赞/签到/邀请/成交，
--     每天各一次、目标为 1 次动作，奖励 2~10 积分。不做运营配置表——与等级阈值同源。
--   * 进度不另存表：直接数当天 user_points_log 里对应 reason 的行数（积分发放即动作事实）。
--     积分接线失败（业务主流程吞掉）时任务进度也不计——两处口径一致，不造第二真相。
--   * claim_date 按 Asia/Shanghai 自然日；uk_task_claim(account_id, task_code, claim_date)
--     兜底"一天一次"，并发双击由唯一键裁决。领取事实 append-only（不撤销、不改写）。
--   * 奖励积分走增长体系（TASK_REWARD），与领取行同一事务；重复领取幂等返回首次奖励值。
-- =====================================================================================

CREATE TABLE growth_task_claim (
    id            BINARY(16)  NOT NULL,
    account_id    BINARY(16)  NOT NULL COMMENT '领取人账号',
    task_code     VARCHAR(32) NOT NULL COMMENT '任务码（POST/COMMENT/LIKE/SIGN_IN/INVITE/TRADE）',
    claim_date    DATE        NOT NULL COMMENT '领取自然日（Asia/Shanghai）',
    reward_points INT         NOT NULL COMMENT '本次发放的奖励积分',
    created_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_claim (account_id, task_code, claim_date),
    KEY idx_task_claim_account (account_id, claim_date)
) ENGINE = InnoDB COMMENT 'USER_OWNED：每日任务领取事实（append-only）';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('growth_task_claim', 'USER_OWNED', NULL, 'account_id', 1, NULL, NULL,
        NULL, 'identity', 'V134__growth_task_claim.sql');
