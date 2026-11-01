-- =====================================================================================
-- V133 邀请码：一人一码、同校兑换、一人只能被邀请一次、邀请双方积分奖励
--
-- 口径：
--   * invite_code 属于邀请人（tenant_id + inviter_id）。生成列 active_inviter 只让
--     ACTIVE 行参与唯一键：同校同一邀请人同时只有一张有效码；作废后重新生成沿用同一行集。
--   * code 是 8 位 Crockford Base32（去掉 I/L/O/U，避免与 0/1 混淆），全局唯一；
--     碰撞由 uk_invite_code 兜底，服务层生成时重试。
--   * invite_redemption：一个账号**终身只能被邀请一次**（uk_invite_invitee），
--     一行同时记录当时发放给邀请人/被邀请人的积分；积分流水由增长体系另记。
--   * 兑换必须同校：code 的 tenant_id 与兑换人的当前学校一致，跨校码按"不存在"处理。
--   * 不存联系方式、不建社交关系，只记账邀请事实与积分奖励。
-- =====================================================================================

CREATE TABLE invite_code (
    id              BINARY(16)  NOT NULL,
    tenant_id       BIGINT      NOT NULL COMMENT '归属学校',
    inviter_id      BINARY(16)  NOT NULL COMMENT '邀请人账号',
    code            VARCHAR(16) NOT NULL COMMENT '邀请码（8 位 Crockford Base32，全局唯一）',
    state           VARCHAR(16) NOT NULL COMMENT 'ACTIVE/DISABLED',
    max_uses        INT         NOT NULL COMMENT '最多可兑换次数',
    used_count      INT         NOT NULL DEFAULT 0 COMMENT '已兑换次数',
    expires_at      DATETIME(6) NULL COMMENT '过期时刻；NULL=不过期',
    created_at      DATETIME(6) NOT NULL,
    updated_at      DATETIME(6) NOT NULL,
    version         BIGINT      NOT NULL DEFAULT 1,
    active_inviter  BINARY(16) GENERATED ALWAYS AS (
        CASE WHEN state = 'ACTIVE' THEN inviter_id ELSE NULL END
    ) STORED COMMENT '有效码的唯一键载体：DISABLED 行落 NULL，不占唯一位',
    PRIMARY KEY (id),
    UNIQUE KEY uk_invite_code (code),
    UNIQUE KEY uk_invite_active_inviter (tenant_id, active_inviter),
    KEY idx_invite_inviter (tenant_id, inviter_id, state, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：邀请码（同校一人同时一张有效码）';

CREATE TABLE invite_redemption (
    id              BINARY(16)  NOT NULL,
    tenant_id       BIGINT      NOT NULL COMMENT '归属学校（与邀请码同校）',
    code_id         BINARY(16)  NOT NULL COMMENT '使用的邀请码',
    inviter_id      BINARY(16)  NOT NULL COMMENT '邀请人',
    invitee_id      BINARY(16)  NOT NULL COMMENT '被邀请人（终身只能被邀请一次）',
    inviter_points  INT         NOT NULL COMMENT '本次发放给邀请人的积分',
    invitee_points  INT         NOT NULL COMMENT '本次发放给被邀请人的积分',
    created_at      DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_invite_invitee (invitee_id),
    KEY idx_invite_redemption_code (code_id, id),
    KEY idx_invite_redemption_inviter (tenant_id, inviter_id, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：邀请兑换事实（append-only）';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('invite_code', 'TENANT_OWNED', 'tenant_id', 'inviter_id', 0, NULL, NULL,
        NULL, 'identity', 'V133__invite_code.sql'),
       ('invite_redemption', 'TENANT_OWNED', 'tenant_id', 'invitee_id', 1, NULL, NULL,
        NULL, 'identity', 'V133__invite_code.sql');
