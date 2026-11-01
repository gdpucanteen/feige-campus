-- =====================================================================================
-- V136 邀请阶梯奖励：邀请人累计邀请到档时，额外发放一次性阶梯积分
--
-- 口径：
--   * 档位分值写在代码里（identity/domain/InviteTier），与 V134 每日任务同口径：
--     运营可配档位需要另一张配置表 + 管理端面，本轮不做，避免"表建了但没人配"。
--   * 阶梯按**校内**累计成功邀请人数达成（与 /invites/me 的 invitedCount 同一个谓词：
--     invite_redemption 的 tenant_id + inviter_id）。积分是账号级事实，跨校跟随账号，
--     但达成与否按学校分别判——同一账号在两所学校各自邀请 3 人，两校各拿一次第一档。
--   * uk_tier_award(tenant_id, account_id, tier) 是"这一档发没发过"的唯一裁决：
--     并发兑换下应用层读到的 invitedCount 可能偏旧，条件 INSERT 的 affected rows 才作数。
--     因此本表按"所有 threshold ≤ 当前人数的档"逐档补发：偏旧的读数只会**推迟**发奖
--     到下一次兑换，绝不会重复发（唯一键挡住）也绝不会永久漏（下一次补足）。
--   * 阶梯行、积分汇总与流水、兑换行、邀请码次数自增在同一个事务里：任一步失败整体回滚，
--     不存在"发了阶梯奖却没有兑换事实"或"有达成行但积分没到账"。
--   * threshold / bonus_points 是达成时刻的快照：以后改档位分值不影响历史凭证。
-- =====================================================================================

CREATE TABLE invite_tier_award (
    id            BINARY(16)  NOT NULL,
    tenant_id     BIGINT      NOT NULL COMMENT '归属学校（阶梯按校内邀请人数达成）',
    account_id    BINARY(16)  NOT NULL COMMENT '邀请人（获奖励的账号）',
    tier          INT         NOT NULL COMMENT '档位序号（InviteTier 稳定编号，从 1 起）',
    threshold     INT         NOT NULL COMMENT '快照：达成本档所需的成功邀请人数',
    bonus_points  INT         NOT NULL COMMENT '快照：本档额外积分',
    invited_count INT         NOT NULL COMMENT '快照：达成时该校内的成功邀请人数',
    created_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_tier_award (tenant_id, account_id, tier),
    KEY idx_tier_award_account (account_id, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：邀请阶梯奖励达成事实（append-only）';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('invite_tier_award', 'TENANT_OWNED', 'tenant_id', 'account_id', 1, NULL, NULL,
        NULL, 'identity', 'V136__invite_tier_award.sql');
