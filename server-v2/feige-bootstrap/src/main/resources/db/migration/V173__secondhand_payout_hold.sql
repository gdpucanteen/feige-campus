-- V173：确认收货后的"售后冻结"——冻结天数后台自配 + 每笔放款的冻结核销台账。
--
-- 口径（owner 2026-11-10）：订单彻底完结前不放款。确认收货时把卖家这笔货款按本租户配置的天数
-- 冻住（看得见、提不走）；冻结期内仲裁裁决退款，直接从这笔钱里原路退，平台不需要向已提现的卖家追偿。

-- 后台设置：一个租户一行。没配过 = 默认 1 天（见 SecondhandPayoutHoldSettings.DEFAULTS）。
CREATE TABLE secondhand_payout_hold_settings (
    tenant_id   BIGINT      NOT NULL COMMENT '租户',
    hold_days   INT         NOT NULL DEFAULT 1 COMMENT '确认收货后货款冻结天数（0 = 关闭冻结，上限 30）',
    revision    INT         NOT NULL DEFAULT 1 COMMENT '保存次数，每次更新 +1',
    updated_at  DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC）',
    updated_by  BINARY(16)  NOT NULL COMMENT '最后操作人账号',
    PRIMARY KEY (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '二手闲置售后冻结天数（运营自助配置）';

-- 冻结核销：一次放款一条。金额是"这一笔货款"，不含跑腿费（跑腿费送达即结给骑手，是另一条钱）。
-- 到期判定用 hold_until；released_at 由解冻任务写入，写成 NULL 表示仍在冻结窗口内。
CREATE TABLE secondhand_payout_hold (
    tenant_id         BIGINT      NOT NULL COMMENT '租户',
    order_id          BINARY(16)  NOT NULL COMMENT '二手订单',
    seller_id         BINARY(16)  NOT NULL COMMENT '卖家（被告知"售后保障中"的那一方）',
    wallet_account_id BINARY(16)  NOT NULL COMMENT '卖家收款钱包账户，提现闸门按它汇总冻结额',
    amount_minor      BIGINT      NOT NULL COMMENT '本笔冻结金额（分）',
    currency          VARCHAR(8)  NOT NULL DEFAULT 'CNY' COMMENT '币种',
    hold_until        DATETIME(6) NOT NULL COMMENT '到点即可提现（入冻时按当时配置的天数算死，改配置不回改已冻结的单）',
    released_at       DATETIME(6) NULL COMMENT '解冻时刻；NULL = 仍在冻结窗口内',
    created_at        DATETIME(6) NOT NULL COMMENT '确认收货（放款）时刻（UTC）',
    PRIMARY KEY (tenant_id, order_id),
    KEY idx_payout_hold_wallet (tenant_id, wallet_account_id, released_at),
    KEY idx_payout_hold_due (released_at, hold_until)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '二手闲置货款售后冻结核销（放款即冻结，到期解冻）';

-- schema 目录登记与建表必须同一条迁移。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_payout_hold_settings', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V173__secondhand_payout_hold.sql'),
    ('secondhand_payout_hold', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V173__secondhand_payout_hold.sql');
