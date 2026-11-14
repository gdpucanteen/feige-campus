-- V164（跑腿费收取规则 v2，2026-11-09）：二手闲置发起的跑腿「按重量档位定价 + 谁承担」。
--
-- 背景（owner 口径，取代 V159 的"费用共担/自付上限"那一套）：
--   * 跑腿费由后台按**重量档位**预设好价格，呼叫时直接取价，不再让发单人填金额、也不再分摊；
--   * 谁付在**发布商品时**选（卖家承担 / 买家承担），默认卖家承担；
--   * 佣金已含在价里（沿用 errand_fulfillment_config 的 platformCommissionBps），不再有"你一半我一半"；
--   * 超过最重档位**不给价**（走人工），所以价目表必须允许"覆盖不到"这个事实存在，不能兜一个"最贵档"。
--
-- 为什么两张表、而不是塞进 errand_fulfillment_config.payload：
--   1. 那张表是「下单冻结策略」的版本链，每行都会快照进订单；价目表是运营改一次全站生效的**目录数据**，
--      历史订单的价格已经在订单自己的 fee 上留了快照，不需要把整张价目表塞进每张单；
--   2. 档位是变长列表（今天 3 档、明天 5 档），塞进 14 格 payload 会逼着所有 ConfigPayload 构造点改签名；
--   3. 运营要能随手改单价，但每次改动必须有审计 —— 所以只留 revision + updated_by，明细在 admin_audit。
--
-- 设计事实：
--   * errand_weight_price_tier 一租户多行，按 tier_no 升序、max_weight_grams 必须递增；
--     "第 N 档" = 重量 ≤ max_weight_grams 且大于上一档上限。第一档从 0 起算（含 0）。
--   * 空表 = 没配价 = 不能用重量计价（服务端回落内置缺省 1kg/3元、3kg/5元、5kg/8元，而不是"免费"）。
--   * errand_secondhand_pricing_settings 一租户一行：开关、默认承担方。
--     没有「超重转人工」这类开关（2026-11-09 owner 定）：超过最重档就不给价、提示联系客服人工报价，
--     系统永远不拿最贵档兜底，也不需要一个多出来的运营旋钮。

CREATE TABLE errand_secondhand_weight_tier (
    tenant_id       BIGINT      NOT NULL COMMENT '租户',
    tier_no         INT         NOT NULL COMMENT '档位序号，从 1 开始连续',
    max_weight_grams INT        NOT NULL COMMENT '本档重量上限（克，含）；必须随档位递增',
    fee_minor       BIGINT      NOT NULL COMMENT '本档跑腿费（分，佣金已含在价内）',
    updated_at      DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC）',
    updated_by      BINARY(16)  NOT NULL COMMENT '最后操作人账号',
    PRIMARY KEY (tenant_id, tier_no),
    UNIQUE KEY uk_tier_weight (tenant_id, max_weight_grams)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '跑腿按重量档位价目表（二手闲置发起用）';

CREATE TABLE errand_secondhand_pricing_settings (
    tenant_id          BIGINT      NOT NULL COMMENT '租户',
    enabled            TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '二手闲置启用"按档位价叫跑腿"；0=入口关闭（服务端拒）',
    default_fee_bearer VARCHAR(16) NOT NULL DEFAULT 'SELLER' COMMENT '发布商品时的默认承担方：SELLER / BUYER',
    revision           INT         NOT NULL DEFAULT 1 COMMENT '保存次数，每次更新 +1',
    updated_at         DATETIME(6) NOT NULL COMMENT '最后更新时间（UTC）',
    updated_by         BINARY(16)  NOT NULL COMMENT '最后操作人账号',
    PRIMARY KEY (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '二手闲置跑腿计价的运营开关（启用 + 默认承担方）';

-- schema 目录登记与建表必须同一条迁移（目录门禁核对 created_by_migration 与真正建表的那条 V）。
INSERT INTO schema_catalog
    (table_name, classification, tenant_column, owner_column, append_only, pii_columns,
     retention_days, tenant_nullable_reason, owner_team, created_by_migration)
VALUES
    ('errand_secondhand_weight_tier', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V164__errand_secondhand_weight_pricing.sql'),
    ('errand_secondhand_pricing_settings', 'TENANT_OWNED', 'tenant_id', NULL, 0, NULL,
     NULL, NULL, 'commerce', 'V164__errand_secondhand_weight_pricing.sql');
