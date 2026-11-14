-- V177：二手售后回冲的两个缺口——卖家欠款台账（第二层）与平台风险准备金兜底（第三层）。
--
-- 背景（owner 2026-11-10 / 设计文档 §12）：确认收货后走仲裁，货款已放给卖家。
-- V176 把退款命令的付款方改成卖家钱包（钱从他自己余额划给买家）；钱包余额不足时
-- （卖家已提现）命令会被资金侧判 REJECTED，买家拿不到钱 —— 这一层就是为此记账：
--   1) 记一条欠款，买家侧退款保持待处理，命令按同一幂等键重投，钱一回正就自动成交；
--   2) 三个前置拦截：提现（可提 = 可用 − 欠款）、发布新商品（有欠款不许再卖）、
--      其他订单放款后不许先提走（退款重投优先占用钱包余额）；
--   3) 极端情况用平台风险准备金把买家先垫上（单笔 <=¥200、后台可配、默认可关），
--      只开一张补偿工单由运营出款，台账记住这张工单，不假装系统已经赔付。

-- 欠款台账：一笔订单一行（同一单同时只会有一条在途退款工单）。
CREATE TABLE secondhand_seller_debt (
    tenant_id         BIGINT      NOT NULL COMMENT '租户',
    order_id          BINARY(16)  NOT NULL COMMENT '产生欠款的售后单（退款工单所在二手订单）',
    seller_id         BINARY(16)  NOT NULL COMMENT '欠款卖家',
    wallet_account_id BINARY(16)  NOT NULL COMMENT '本该出款却余额不足的卖家钱包账户（提现闸门按它汇总欠款）',
    amount_minor      BIGINT      NOT NULL COMMENT '欠款本金（分）；同单重复上报取较大值，不累加',
    recovered_minor   BIGINT      NOT NULL DEFAULT 0 COMMENT '已冲销金额（分）：退款最终成交/人工清偿时累加',
    currency          VARCHAR(8)  NOT NULL DEFAULT 'CNY' COMMENT '币种',
    reserve_case_id   BINARY(16)  NULL COMMENT '平台风险准备金代为赔付的补偿工单；NULL = 仍由卖家承担',
    created_at        DATETIME(6) NOT NULL COMMENT '首次记账时刻（UTC）',
    updated_at        DATETIME(6) NOT NULL COMMENT '最后更新时刻（UTC）',
    PRIMARY KEY (tenant_id, order_id),
    KEY idx_seller_debt_wallet (tenant_id, wallet_account_id),
    KEY idx_seller_debt_seller (tenant_id, seller_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '二手售后回冲欠款台账（卖家钱包付不出时记账，提现/发布/放款前置拦截）';

-- 风险准备金设置：一个租户一行。没配过 = 关闭（见 SecondhandRiskReserveSettings.DEFAULTS）。
CREATE TABLE secondhand_risk_reserve_settings (
    tenant_id           BIGINT      NOT NULL COMMENT '租户',
    enabled             TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '风险准备金兜底开关（默认关闭，owner 口径）',
    per_case_limit_minor BIGINT     NOT NULL DEFAULT 20000 COMMENT '单笔兜底上限（分），硬上限 20000 = ¥200',
    revision            INT         NOT NULL DEFAULT 1 COMMENT '保存次数，每次更新 +1',
    updated_at          DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC）',
    updated_by          BINARY(16)  NOT NULL COMMENT '最后操作人账号',
    PRIMARY KEY (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '二手售后平台风险准备金兜底（单笔限额由运营自配，默认可关）';

-- schema 目录登记与建表必须同一条迁移。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('secondhand_seller_debt', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V177__secondhand_seller_debt.sql'),
    ('secondhand_risk_reserve_settings', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V177__secondhand_seller_debt.sql');