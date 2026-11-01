-- =====================================================================================
-- V135 积分兑换商城：校内奖励目录 + 兑换事实（含到店核销码）
--
-- 口径：
--   * growth_reward 是学校自配的目录（TENANT_OWNED）：code 是校内稳定标识（uk_reward_code），
--     管理端按 code 幂等建档；cost_points / 库存 / 限购 / 有效期 / 上下架都是目录事实，
--     不是用户事实。不预置任何示例商品——没有学校配置就没有可兑的东西。
--   * 库存与限购的真裁决都落在 SQL 条件 UPDATE 上（stock_used < stock_total、
--     已兑次数 < per_account_limit）：并发双击应用层"先查后加"必然超发。
--   * stock_total = NULL 表示不限量（与活动 capacity=0 同口径的"不设上限"），
--     不是零库存。per_account_limit ≥ 1。
--   * reward_redemption 是 append-once 事实行：兑换时快照 code/name/cost_points，
--     目录改名改价不影响历史兑换凭证。claim_code 是到店核销码（全局唯一）。
--   * idem_key 取契约要求的 Idempotency-Key 头，uk_redemption_idem(account_id, idem_key)
--     裁决重放：同键二次提交返回首次那张兑换单，不重复扣分、不重复占库存。
--   * 扣分（user_points 汇总 + 流水）与兑换行、库存自增在同一事务任一步失败整体回滚；
--     取消（CANCELLED）在同一事务把库存还回去。
-- =====================================================================================

CREATE TABLE growth_reward (
    id                BINARY(16)  NOT NULL,
    tenant_id         BIGINT      NOT NULL COMMENT '归属学校（目录按校配置）',
    code              VARCHAR(32) NOT NULL COMMENT '奖励码（校内唯一、稳定标识）',
    name              VARCHAR(64) NOT NULL COMMENT '展示名称',
    description       VARCHAR(255) NULL COMMENT '使用说明/兑换地点；NULL=无说明',
    cost_points       INT         NOT NULL COMMENT '兑换所需积分（≥1）',
    stock_total       INT         NULL COMMENT '库存总数；NULL=不限量（不是零库存）',
    stock_used        INT         NOT NULL DEFAULT 0 COMMENT '已兑出数量（含待核销）',
    per_account_limit INT         NOT NULL DEFAULT 1 COMMENT '每人限兑次数',
    starts_at         DATETIME(6) NULL COMMENT '开兑时刻；NULL=立即开兑',
    expires_at        DATETIME(6) NULL COMMENT '截止时刻；NULL=不过期',
    state             VARCHAR(16) NOT NULL COMMENT 'ACTIVE/CLOSED（下架）',
    created_at        DATETIME(6) NOT NULL,
    updated_at        DATETIME(6) NOT NULL,
    version           BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_reward_code (tenant_id, code),
    KEY idx_reward_list (tenant_id, state, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：积分奖励目录（校内配置）';

CREATE TABLE reward_redemption (
    id            BINARY(16)   NOT NULL,
    tenant_id     BIGINT       NOT NULL COMMENT '归属学校（与目录同校）',
    account_id    BINARY(16)   NOT NULL COMMENT '兑换人',
    reward_id     BINARY(16)   NOT NULL COMMENT '目录行',
    reward_code   VARCHAR(32)  NOT NULL COMMENT '快照：兑换时的奖励码',
    reward_name   VARCHAR(64)  NOT NULL COMMENT '快照：兑换时的名称（改目录不影响历史凭证）',
    cost_points   INT          NOT NULL COMMENT '快照：本次扣掉的积分',
    claim_code    VARCHAR(16)  NOT NULL COMMENT '到店核销码（全局唯一，8 位 Crockford Base32）',
    idem_key      VARCHAR(64)  NOT NULL COMMENT '客户端幂等键（Idempotency-Key 头）',
    state         VARCHAR(16)  NOT NULL COMMENT 'REDEEMED（待核销）/FULFILLED（已核销）/CANCELLED（已撤销）',
    created_at    DATETIME(6)  NOT NULL,
    fulfilled_at  DATETIME(6)  NULL COMMENT '核销时刻；未核销为 NULL',
    fulfilled_by  BINARY(16)   NULL COMMENT '核销操作人（管理端账号）',
    version       BIGINT       NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_redemption_claim (claim_code),
    UNIQUE KEY uk_redemption_idem (account_id, idem_key),
    KEY idx_redemption_account (tenant_id, account_id, id),
    KEY idx_redemption_reward (reward_id, state, id),
    KEY idx_redemption_state (tenant_id, state, id)
) ENGINE = InnoDB COMMENT 'TENANT_OWNED：积分兑换事实（含核销状态）';

INSERT INTO schema_catalog (table_name, classification, tenant_column, owner_column, append_only,
                            pii_columns, retention_days, tenant_nullable_reason, owner_team,
                            created_by_migration)
VALUES ('growth_reward', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL, NULL,
        NULL, 'identity', 'V135__growth_reward_redemption.sql'),
       ('reward_redemption', 'TENANT_OWNED', 'tenant_id', 'account_id', 0, NULL, NULL,
        NULL, 'identity', 'V135__growth_reward_redemption.sql');
